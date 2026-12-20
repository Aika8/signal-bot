package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The rejection messages name the numbers behind each limit (AUTO-20261201-13). */
class RiskLimitMessageTest {

    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");
    private static final RiskLimits LIMITS = RiskLimits.defaults();
    private final RiskLimitEvaluator evaluator = new RiskLimitEvaluator(LIMITS);

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, new BigDecimal("1"), null, null, null,
                0.7, "test", NOW.plus(Duration.ofMinutes(30)));
    }

    private static RiskContext ctx(int executed, int openCount, boolean held, Instant openedAt,
                                   String dailyPnlPct, boolean gain) {
        return new RiskContext(executed, openCount, held, openedAt,
                new BigDecimal("1000000"), held ? new BigDecimal("50000") : BigDecimal.ZERO,
                new BigDecimal("10000"), new BigDecimal(dailyPnlPct), NOW, gain);
    }

    private RiskDecision reject(Action action, RiskContext c, RejectionReason expected) {
        RiskDecision d = evaluator.evaluate(verdict(action), c);
        assertFalse(d.allowed());
        assertEquals(expected, d.reason());
        return d;
    }

    @Test
    void dailyLossStopNamesTheLossAndTheLimit() {
        RiskDecision d = reject(Action.BUY, ctx(0, 0, false, null, "-0.0315", false), RejectionReason.DAILY_LOSS_STOP);
        assertEquals("Daily loss stop hit: realized P&L today -3.15% of total value (limit -3.00%); "
                + "new BUYs blocked until the next day", d.message());
    }

    @Test
    void dailyLossPercentageRoundsHalfUp() {
        // -0.031250 -> -3.125% -> HALF_UP -> -3.13% (HALF_EVEN would give -3.12%)
        RiskDecision d = reject(Action.BUY, ctx(0, 0, false, null, "-0.031250", false), RejectionReason.DAILY_LOSS_STOP);
        assertEquals("Daily loss stop hit: realized P&L today -3.13% of total value (limit -3.00%); "
                + "new BUYs blocked until the next day", d.message());
    }

    @Test
    void maxTradesNamesTheCount() {
        RiskDecision d = reject(Action.BUY, ctx(2, 0, false, null, "0", false), RejectionReason.MAX_TRADES_PER_DAY);
        assertEquals("Max 2 executed trades per day reached (2 of 2 today)", d.message());
    }

    @Test
    void minHoldingNamesTheEarliestAllowedSell() {
        Instant openedAt = Instant.parse("2026-12-01T14:30:00Z");
        RiskDecision d = reject(Action.SELL, ctx(0, 1, true, openedAt, "0", true), RejectionReason.MIN_HOLDING_PERIOD);
        assertEquals("Minimum holding period of 24h not met for a gain-taking sell (allowed from 2026-12-02T14:30:00Z)",
                d.message());
    }

    @Test
    void maxOpenPositionsNamesTheCount() {
        RiskDecision d = reject(Action.BUY, ctx(0, 5, false, null, "0", false), RejectionReason.MAX_OPEN_POSITIONS);
        assertEquals("Max 5 open positions reached (5 of 5 open)", d.message());
    }
}
