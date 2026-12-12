package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which rejection reason {@link RiskLimitEvaluator} reports when one verdict breaks several limits at once (SB-216).
 * Concentration is left out: it caps the BUY size in {@code PositionSizer} instead of rejecting.
 * Every case runs against {@link RiskLimits#defaults()} and against a second set of limits built with the
 * 5-argument constructor, so the order does not hinge on the default numbers.
 */
class RiskOrderTest {

    private static final Instant NOW = Instant.parse("2026-12-12T15:00:00Z");

    static Stream<RiskLimits> limits() {
        return Stream.of(
                RiskLimits.defaults(),
                new RiskLimits(4, Duration.ofHours(48), new BigDecimal("0.30"), 3, new BigDecimal("0.05")));
    }

    private static Verdict verdict(Action action) {
        return new Verdict("MSFT", action, new BigDecimal("1"), null, null, null,
                0.7, "risk order", NOW.plus(Duration.ofMinutes(30)));
    }

    /** Daily P&L at exactly the loss stop (the stop fires at {@code <= -stop}). */
    private static BigDecimal atLossStop(RiskLimits l) {
        return l.dailyLossStopPct().negate();
    }

    /** Opened half the minimum holding period ago, so a gain-taking sell breaks the holding rule. */
    private static Instant tooRecent(RiskLimits l) {
        return NOW.minus(l.minHoldingPeriod().dividedBy(2));
    }

    private static RiskContext ctx(int executed, int openCount, boolean held, Instant openedAt,
                                   BigDecimal pnlPct, boolean gain) {
        return new RiskContext(executed, openCount, held, openedAt,
                new BigDecimal("1000000"), held ? new BigDecimal("50000") : BigDecimal.ZERO,
                new BigDecimal("10000"), pnlPct, NOW, gain);
    }

    private static void assertRejected(RejectionReason expected, RiskDecision decision) {
        assertFalse(decision.allowed(), "expected a rejection with " + expected);
        assertEquals(expected, decision.reason());
    }

    @ParameterizedTest
    @MethodSource("limits")
    void buyBreakingDailyLossAndTradesPerDayGetsDailyLossStop(RiskLimits l) {
        RiskContext c = ctx(l.maxExecutedTradesPerDay(), 0, false, null, atLossStop(l), false);
        assertRejected(RejectionReason.DAILY_LOSS_STOP, new RiskLimitEvaluator(l).evaluate(verdict(Action.BUY), c));
    }

    @ParameterizedTest
    @MethodSource("limits")
    void buyBreakingDailyLossTradesPerDayAndOpenPositionsGetsDailyLossStop(RiskLimits l) {
        RiskContext c = ctx(l.maxExecutedTradesPerDay(), l.maxOpenPositions(), false, null, atLossStop(l), false);
        assertRejected(RejectionReason.DAILY_LOSS_STOP, new RiskLimitEvaluator(l).evaluate(verdict(Action.BUY), c));
    }

    @ParameterizedTest
    @MethodSource("limits")
    void buyBreakingTradesPerDayAndOpenPositionsGetsMaxTradesPerDay(RiskLimits l) {
        RiskContext c = ctx(l.maxExecutedTradesPerDay(), l.maxOpenPositions(), false, null, BigDecimal.ZERO, false);
        assertRejected(RejectionReason.MAX_TRADES_PER_DAY,
                new RiskLimitEvaluator(l).evaluate(verdict(Action.BUY), c));
    }

    @ParameterizedTest
    @MethodSource("limits")
    void gainTakingSellBreakingTradesPerDayAndHoldingGetsMaxTradesPerDay(RiskLimits l) {
        RiskContext c = ctx(l.maxExecutedTradesPerDay(), 1, true, tooRecent(l), BigDecimal.ZERO, true);
        assertRejected(RejectionReason.MAX_TRADES_PER_DAY,
                new RiskLimitEvaluator(l).evaluate(verdict(Action.SELL), c));
    }

    @ParameterizedTest
    @MethodSource("limits")
    void gainTakingSellBreakingTradesPerDayHoldingAndDailyLossGetsMaxTradesPerDay(RiskLimits l) {
        // The daily loss stop blocks only BUYs, so it never wins for a SELL.
        RiskContext c = ctx(l.maxExecutedTradesPerDay(), 1, true, tooRecent(l), atLossStop(l), true);
        assertRejected(RejectionReason.MAX_TRADES_PER_DAY,
                new RiskLimitEvaluator(l).evaluate(verdict(Action.SELL), c));
    }

    @ParameterizedTest
    @MethodSource("limits")
    void lossCuttingSellInsideHoldingPeriodIsAllowed(RiskLimits l) {
        RiskContext c = ctx(0, 1, true, tooRecent(l), BigDecimal.ZERO, false);
        assertTrue(new RiskLimitEvaluator(l).evaluate(verdict(Action.SELL), c).allowed());
    }

    @ParameterizedTest
    @MethodSource("limits")
    void lossCuttingSellInsideHoldingPeriodWithEveryOtherLimitBrokenIsAllowed(RiskLimits l) {
        // Trades per day maxed, open positions full, daily loss stop hit, opened a moment ago.
        RiskContext c = ctx(l.maxExecutedTradesPerDay(), l.maxOpenPositions(), true, NOW, atLossStop(l), false);
        assertTrue(new RiskLimitEvaluator(l).evaluate(verdict(Action.SELL), c).allowed());
    }
}
