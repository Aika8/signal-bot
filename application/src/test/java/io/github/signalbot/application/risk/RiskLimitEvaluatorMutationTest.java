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

/**
 * Kills the mutants of {@link RiskLimitEvaluator} that the other risk tests let survive (SB-713, report
 * {@code docs/backlog/reports/SB-713.md}). Messages are checked only by the prefix that AUTO-20261201-13 promises to
 * keep, never the full text.
 */
class RiskLimitEvaluatorMutationTest {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");
    private static final RiskLimits LIMITS = RiskLimits.defaults();
    private final RiskLimitEvaluator evaluator = new RiskLimitEvaluator(LIMITS);

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, new BigDecimal("1"), null, null, null,
                0.7, "test", NOW.plus(Duration.ofMinutes(30)));
    }

    private static RiskContext ctx(int executed, int openCount, boolean held, Instant openedAt, boolean gain) {
        return new RiskContext(executed, openCount, held, openedAt,
                new BigDecimal("1000000"), held ? new BigDecimal("50000") : BigDecimal.ZERO,
                new BigDecimal("10000"), BigDecimal.ZERO, NOW, gain);
    }

    @Test
    void holdingPeriodNeverBlocksABuy() {
        // Held symbol opened an hour ago with the gain flag set: only a SELL is held back by the holding period.
        RiskContext c = ctx(0, 1, true, NOW.minus(Duration.ofHours(1)), true);
        assertTrue(evaluator.evaluate(verdict(Action.BUY), c).allowed());
    }

    @Test
    void holdingPeriodNeedsTheSymbolToBeHeld() {
        // An opening time without a held symbol does not start a holding period.
        RiskContext c = ctx(0, 0, false, NOW.minus(Duration.ofHours(1)), true);
        assertTrue(evaluator.evaluate(verdict(Action.SELL), c).allowed());
    }

    @Test
    void openPositionCapBlocksOnlyBuys() {
        RiskContext c = ctx(0, LIMITS.maxOpenPositions(), false, null, false);
        assertTrue(evaluator.evaluate(verdict(Action.SELL), c).allowed());
    }

    @Test
    void anExactHalfInTheDailyPercentageRoundsAwayFromZero() {
        // -1 / 2 000 000 = -0.0000005: HALF_UP -> -0.000001 (HALF_EVEN and HALF_DOWN give 0.000000)
        assertEquals(new BigDecimal("-0.000001"),
                RiskLimitEvaluator.dailyPnlPct(new BigDecimal("-1"), new BigDecimal("2000000")));
        // 3 / 2 000 000 = 0.0000015: HALF_UP and HALF_EVEN -> 0.000002, HALF_DOWN -> 0.000001
        assertEquals(new BigDecimal("0.000002"),
                RiskLimitEvaluator.dailyPnlPct(new BigDecimal("3"), new BigDecimal("2000000")));
    }

    @Test
    void tradeLimitMessageNamesTheTradeLimit() {
        RiskDecision d = evaluator.evaluate(verdict(Action.BUY), ctx(LIMITS.maxExecutedTradesPerDay(), 0, false,
                null, false));
        assertFalse(d.allowed());
        assertTrue(d.message().startsWith("Max " + LIMITS.maxExecutedTradesPerDay() + " executed trades per day reached"),
                d.message());
    }

    @Test
    void openPositionsMessageNamesThePositionLimit() {
        RiskDecision d = evaluator.evaluate(verdict(Action.BUY), ctx(0, LIMITS.maxOpenPositions(), false, null,
                false));
        assertFalse(d.allowed());
        assertTrue(d.message().startsWith("Max " + LIMITS.maxOpenPositions() + " open positions reached"),
                d.message());
    }

    @Test
    void holdingMessageNamesThePeriodInHours() {
        RiskDecision d = evaluator.evaluate(verdict(Action.SELL), ctx(0, 1, true, NOW.minus(Duration.ofHours(1)),
                true));
        assertFalse(d.allowed());
        assertTrue(d.message().startsWith("Minimum holding period of " + LIMITS.minHoldingPeriod().toHours()
                + "h not met for a gain-taking sell"), d.message());
    }
}
