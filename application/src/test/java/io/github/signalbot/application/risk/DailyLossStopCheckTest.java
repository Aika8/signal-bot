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
 * The daily loss stop as one rule (AUTO-20261212-6): {@link RiskLimitEvaluator#dailyLossStopHit} and
 * {@link RiskLimitEvaluator#dailyPnlPct} give the same answer {@code evaluate} gives a BUY verdict.
 */
class DailyLossStopCheckTest {

    private static final BigDecimal TOTAL = new BigDecimal("1000000");
    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private final RiskLimitEvaluator evaluator = new RiskLimitEvaluator(RiskLimits.defaults());

    @Test
    void percentageIsScaleSixHalfUp() {
        assertEquals(new BigDecimal("-0.031500"), RiskLimitEvaluator.dailyPnlPct(new BigDecimal("-31500"), TOTAL));
        assertEquals(new BigDecimal("-0.000001"), RiskLimitEvaluator.dailyPnlPct(new BigDecimal("-1"),
                new BigDecimal("1500000")));
    }

    @Test
    void percentageIsZeroWhenTheTotalIsNotPositive() {
        assertEquals(BigDecimal.ZERO, RiskLimitEvaluator.dailyPnlPct(new BigDecimal("-31500"), BigDecimal.ZERO));
        assertEquals(BigDecimal.ZERO, RiskLimitEvaluator.dailyPnlPct(new BigDecimal("-31500"),
                new BigDecimal("-5")));
    }

    @Test
    void stopIsHitAtAndBeyondMinusThreePercent() {
        assertTrue(evaluator.dailyLossStopHit(new BigDecimal("-31500"), TOTAL));
        assertTrue(evaluator.dailyLossStopHit(new BigDecimal("-30000"), TOTAL));
    }

    @Test
    void stopIsNotHitAboveMinusThreePercentOrWithoutATotal() {
        assertFalse(evaluator.dailyLossStopHit(new BigDecimal("-29000"), TOTAL));
        assertFalse(evaluator.dailyLossStopHit(BigDecimal.ZERO, TOTAL));
        assertFalse(evaluator.dailyLossStopHit(new BigDecimal("5000"), TOTAL));
        assertFalse(evaluator.dailyLossStopHit(new BigDecimal("-31500"), BigDecimal.ZERO));
    }

    @Test
    void evaluateAgreesWithTheFillTimeCheck() {
        for (String realized : new String[] {"-31500", "-30000", "-29999", "-29000", "0", "1000"}) {
            BigDecimal pct = RiskLimitEvaluator.dailyPnlPct(new BigDecimal(realized), TOTAL);
            RiskContext ctx = new RiskContext(0, 0, false, null, TOTAL, BigDecimal.ZERO,
                    new BigDecimal("10000"), pct, NOW, false);
            Verdict buy = new Verdict("AAPL", Action.BUY, BigDecimal.ONE, null, null, null, 0.7, "test",
                    NOW.plus(Duration.ofMinutes(30)));
            boolean rejected = evaluator.evaluate(buy, ctx).reason() == RejectionReason.DAILY_LOSS_STOP;
            assertEquals(evaluator.dailyLossStopHit(new BigDecimal(realized), TOTAL), rejected, realized);
        }
    }
}
