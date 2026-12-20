package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/**
 * Pure evaluator of the hard risk limits. Returns the first violated limit, so
 * the rejection reason is deterministic. HOLD verdicts are always allowed.
 * Single-symbol concentration is not checked here: it caps the BUY size in
 * {@code PositionSizer} instead of rejecting (D-003).
 */
public final class RiskLimitEvaluator {

    private final RiskLimits limits;

    public RiskLimitEvaluator(RiskLimits limits) {
        this.limits = limits;
    }

    public RiskDecision evaluate(Verdict verdict, RiskContext ctx) {
        Action action = verdict.action();
        if (action == Action.HOLD) {
            return RiskDecision.allow();
        }

        if (action == Action.BUY && breachesDailyLossStop(ctx)) {
            return RiskDecision.reject(RejectionReason.DAILY_LOSS_STOP,
                    "Daily loss stop hit: realized P&L today " + signedPct(ctx.dailyPnlPct())
                            + " of total value (limit " + signedPct(limits.dailyLossStopPct().negate())
                            + "); new BUYs blocked until the next day");
        }

        // A SELL of a held symbol that does not realise a gain only lowers risk: not limited
        // by the daily trade count (Backlog run, AUTO-20261203-7). It still counts once executed.
        if (ctx.executedTradesToday() >= limits.maxExecutedTradesPerDay()
                && !(action == Action.SELL && ctx.symbolHeld() && !ctx.sellRealizesGain())) {
            return RiskDecision.reject(RejectionReason.MAX_TRADES_PER_DAY,
                    "Max " + limits.maxExecutedTradesPerDay() + " executed trades per day reached ("
                            + ctx.executedTradesToday() + " of " + limits.maxExecutedTradesPerDay() + " today)");
        }

        if (action == Action.SELL && ctx.sellRealizesGain() && violatesMinHolding(ctx)) {
            return RiskDecision.reject(RejectionReason.MIN_HOLDING_PERIOD,
                    "Minimum holding period of " + limits.minHoldingPeriod().toHours()
                            + "h not met for a gain-taking sell (allowed from "
                            + ctx.symbolOpenedAt().plus(limits.minHoldingPeriod()) + ")");
        }

        if (action == Action.BUY && !ctx.symbolHeld()
                && ctx.openPositionCount() >= limits.maxOpenPositions()) {
            return RiskDecision.reject(RejectionReason.MAX_OPEN_POSITIONS,
                    "Max " + limits.maxOpenPositions() + " open positions reached ("
                            + ctx.openPositionCount() + " of " + limits.maxOpenPositions() + " open)");
        }

        return RiskDecision.allow();
    }

    private boolean breachesDailyLossStop(RiskContext ctx) {
        return atOrBelowLossStop(ctx.dailyPnlPct());
    }

    /**
     * Whether today's realized P&amp;L of {@code realizedTodayKzt} against a total value of {@code totalKzt} has
     * reached the daily loss stop: the same comparison {@link #evaluate} uses for a BUY verdict, so the fill-time check
     * cannot drift from it (AUTO-20261212-6).
     */
    public boolean dailyLossStopHit(BigDecimal realizedTodayKzt, BigDecimal totalKzt) {
        return atOrBelowLossStop(dailyPnlPct(realizedTodayKzt, totalKzt));
    }

    /**
     * Today's realized P&amp;L as a fraction of the total value: scale 6, HALF_UP; {@code 0} when the total is not
     * positive.
     */
    public static BigDecimal dailyPnlPct(BigDecimal realizedTodayKzt, BigDecimal totalKzt) {
        return totalKzt.signum() > 0
                ? realizedTodayKzt.divide(totalKzt, 6, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
    }

    private boolean atOrBelowLossStop(BigDecimal dailyPnlPct) {
        return dailyPnlPct.compareTo(limits.dailyLossStopPct().negate()) <= 0;
    }

    /** A signed fraction as a percentage for a message: {@code -0.0315} becomes {@code -3.15%}; 2 decimals, HALF_UP. */
    private static String signedPct(BigDecimal fraction) {
        BigDecimal pct = fraction.movePointRight(2).setScale(2, RoundingMode.HALF_UP);
        return (pct.signum() < 0 ? "" : "+") + pct.toPlainString() + "%";
    }

    private boolean violatesMinHolding(RiskContext ctx) {
        if (!ctx.symbolHeld() || ctx.symbolOpenedAt() == null) {
            return false;
        }
        Instant earliestSell = ctx.symbolOpenedAt().plus(limits.minHoldingPeriod());
        return ctx.now().isBefore(earliestSell);
    }
}
