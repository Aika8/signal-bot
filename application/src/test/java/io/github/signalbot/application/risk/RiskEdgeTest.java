package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The daily-loss, trade-count and holding-period limits exactly at their edges (SB-217). */
class RiskEdgeTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final RiskLimits LIMITS = RiskLimits.defaults();
    private final RiskLimitEvaluator evaluator = new RiskLimitEvaluator(LIMITS);

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, new BigDecimal("1"), null, null, null,
                0.7, "test", NOW.plus(Duration.ofMinutes(30)));
    }

    /** A BUY of a symbol not held: nothing executed, no open positions, the given daily P&L. */
    private static RiskContext buy(int executedToday, BigDecimal dailyPnlPct) {
        return new RiskContext(executedToday, 0, false, null,
                new BigDecimal("1000000"), BigDecimal.ZERO, new BigDecimal("10000"),
                dailyPnlPct, NOW, false);
    }

    /** A gain-taking SELL of a held symbol opened at {@code openedAt}. */
    private static RiskContext gainSell(Instant openedAt) {
        return new RiskContext(0, 1, true, openedAt,
                new BigDecimal("1000000"), new BigDecimal("50000"), BigDecimal.ZERO,
                BigDecimal.ZERO, NOW, true);
    }

    @Test
    void dailyLossExactlyAtStopBlocksBuy() {
        BigDecimal atStop = LIMITS.dailyLossStopPct().negate();
        RiskDecision decision = evaluator.evaluate(verdict(Action.BUY), buy(0, atStop));
        assertFalse(decision.allowed());
        assertEquals(RejectionReason.DAILY_LOSS_STOP, decision.reason());
    }

    @Test
    void dailyLossJustAboveStopAllowsBuy() {
        // -3 % + 0.0001 percentage point = -2.9999 %
        BigDecimal justAbove = LIMITS.dailyLossStopPct().negate().add(new BigDecimal("0.000001"));
        assertTrue(evaluator.evaluate(verdict(Action.BUY), buy(0, justAbove)).allowed());
    }

    @Test
    void tradesOneBelowLimitAllowBuy() {
        RiskContext ctx = buy(LIMITS.maxExecutedTradesPerDay() - 1, BigDecimal.ZERO);
        assertTrue(evaluator.evaluate(verdict(Action.BUY), ctx).allowed());
    }

    @Test
    void tradesAtLimitBlockBuy() {
        RiskContext ctx = buy(LIMITS.maxExecutedTradesPerDay(), BigDecimal.ZERO);
        RiskDecision decision = evaluator.evaluate(verdict(Action.BUY), ctx);
        assertFalse(decision.allowed());
        assertEquals(RejectionReason.MAX_TRADES_PER_DAY, decision.reason());
    }

    @Test
    void gainSellExactlyAtMinHoldingIsAllowed() {
        RiskContext ctx = gainSell(NOW.minus(LIMITS.minHoldingPeriod()));
        assertTrue(evaluator.evaluate(verdict(Action.SELL), ctx).allowed());
    }

    @Test
    void gainSellOneSecondBeforeMinHoldingIsBlocked() {
        RiskContext ctx = gainSell(NOW.minus(LIMITS.minHoldingPeriod()).plusSeconds(1));
        RiskDecision decision = evaluator.evaluate(verdict(Action.SELL), ctx);
        assertFalse(decision.allowed());
        assertEquals(RejectionReason.MIN_HOLDING_PERIOD, decision.reason());
    }

    @Test
    void heldSymbolWithoutOpenedAtIsNeverBlockedByHolding() {
        RiskDecision decision = evaluator.evaluate(verdict(Action.SELL), gainSell(null));
        assertTrue(decision.allowed());
    }
}
