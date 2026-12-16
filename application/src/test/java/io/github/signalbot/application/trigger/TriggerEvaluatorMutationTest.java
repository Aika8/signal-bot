package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kills the mutants of {@link TriggerEvaluator} that survived the existing tests (SB-701, report in
 * {@code docs/backlog/reports/SB-701.md}): the rounding of the percent in the T1 reason, the T3 key and
 * signal fields, and the T2 signal fields.
 */
class TriggerEvaluatorMutationTest {

    private static final Instant T0 = Instant.parse("2026-10-23T15:00:00Z");
    private static final LocalDate EARNINGS = LocalDate.of(2026, 10, 25);

    private static TriggerEvaluator evaluator() {
        return new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));
    }

    /** |310.01 - 300| / 300 = 0.033367 (6 decimals) = 3.3367 %: rounded half up to 3.34, not cut to 3.33. */
    @Test
    void reasonRoundsThePercentHalfUpRatherThanCuttingIt() {
        TriggerEvaluator e = evaluator();
        e.onPriceTick("AAPL", new BigDecimal("300"), T0);

        TriggerSignal signal = e.onPriceTick("AAPL", new BigDecimal("310.01"), T0.plusSeconds(60)).orElseThrow();

        assertEquals("price moved 3.34% within 15m", signal.reason());
    }

    @Test
    void earningsOnTheSameDateFireOncePerSymbol() {
        TriggerEvaluator e = evaluator();

        assertTrue(e.onEarnings("AAPL", EARNINGS, T0).isPresent());
        assertTrue(e.onEarnings("MSFT", EARNINGS, T0).isPresent());
        assertTrue(e.onEarnings("MSFT", EARNINGS, T0.plusSeconds(60)).isEmpty());
    }

    @Test
    void earningsSignalCarriesSymbolTypeDateAndTime() {
        Instant now = T0.plus(Duration.ofHours(3));

        TriggerSignal signal = evaluator().onEarnings("MSFT", EARNINGS, now).orElseThrow();

        assertEquals(new TriggerSignal("MSFT", TriggerType.EARNINGS, "earnings on 2026-10-25", now), signal);
    }

    @Test
    void newsSignalCarriesSymbolTypeHeadlineAndTime() {
        Instant now = T0.plus(Duration.ofMinutes(7));

        TriggerSignal signal = evaluator().onNews("MSFT", "Microsoft beats", now).orElseThrow();

        assertEquals(new TriggerSignal("MSFT", TriggerType.NEWS, "news: Microsoft beats", now), signal);
    }
}
