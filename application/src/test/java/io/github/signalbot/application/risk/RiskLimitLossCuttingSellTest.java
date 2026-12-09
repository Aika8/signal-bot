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

/** At the daily trade limit, only a SELL of a held symbol that does not realise a gain still passes. */
class RiskLimitLossCuttingSellTest {

    private static final Instant NOW = Instant.parse("2026-10-23T10:00:00Z");
    private final RiskLimitEvaluator evaluator = new RiskLimitEvaluator(RiskLimits.defaults());
    private final int atLimit = RiskLimits.defaults().maxExecutedTradesPerDay();

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, new BigDecimal("1"), null, null, null,
                0.7, "test", NOW.plus(Duration.ofMinutes(30)));
    }

    private RiskContext ctx(int executed, boolean held, boolean sellRealizesGain) {
        return new RiskContext(
                executed, held ? 1 : 0, held, held ? NOW.minus(Duration.ofHours(48)) : null,
                new BigDecimal("1000000"), held ? new BigDecimal("100000") : BigDecimal.ZERO,
                new BigDecimal("100000"), BigDecimal.ZERO, NOW, sellRealizesGain);
    }

    @Test
    void lossCuttingSellOfHeldSymbolIsAllowedAtTheTradeLimit() {
        assertTrue(evaluator.evaluate(verdict(Action.SELL), ctx(atLimit, true, false)).allowed());
    }

    @Test
    void lossCuttingSellIsAllowedAboveTheTradeLimitToo() {
        assertTrue(evaluator.evaluate(verdict(Action.SELL), ctx(atLimit + 3, true, false)).allowed());
    }

    @Test
    void gainTakingSellIsStillRejectedAtTheTradeLimit() {
        RiskDecision decision = evaluator.evaluate(verdict(Action.SELL), ctx(atLimit, true, true));
        assertFalse(decision.allowed());
        assertEquals(RejectionReason.MAX_TRADES_PER_DAY, decision.reason());
    }

    @Test
    void sellOfSymbolNotHeldIsStillRejectedAtTheTradeLimit() {
        RiskDecision decision = evaluator.evaluate(verdict(Action.SELL), ctx(atLimit, false, false));
        assertFalse(decision.allowed());
        assertEquals(RejectionReason.MAX_TRADES_PER_DAY, decision.reason());
    }

    @Test
    void buyIsStillRejectedAtTheTradeLimit() {
        RiskDecision decision = evaluator.evaluate(verdict(Action.BUY), ctx(atLimit, true, false));
        assertFalse(decision.allowed());
        assertEquals(RejectionReason.MAX_TRADES_PER_DAY, decision.reason());
    }
}
