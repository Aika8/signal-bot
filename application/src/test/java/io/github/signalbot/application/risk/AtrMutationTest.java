package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Kills the mutants of {@link Atr} that the other ATR tests let survive (SB-710, report
 * {@code docs/backlog/reports/SB-710.md}): the rounding mode at each division must be {@code HALF_UP} (SB-003), which
 * only shows on an exact half at the seventh decimal.
 */
class AtrMutationTest {

    private static final LocalDate START = LocalDate.of(2026, 11, 2);

    private static DailyBar bar(int day, String high, String low, String close) {
        BigDecimal l = new BigDecimal(low);
        return new DailyBar(START.plusDays(day), l, new BigDecimal(high), l, new BigDecimal(close), 1_000L);
    }

    /* Every bar closes at 10.00, so each gap is half the range and TR = high − low. */
    private static final DailyBar B0 = bar(0, "10.25", "9.75", "10.00");
    private static final DailyBar HALF = bar(1, "10.25", "9.75", "10.00");                // TR = 0.500000
    private static final DailyBar HALF_PLUS = bar(2, "10.2500005", "9.7499995", "10.00"); // TR = 0.500001

    @Test
    void anExactHalfInTheFirstMeanRoundsUp() {
        // period 2: (0.500000 + 0.500001) / 2 = 0.5000005 -> HALF_UP 0.500001 (HALF_EVEN and HALF_DOWN give 0.500000)
        List<DailyBar> bars = List.of(B0, HALF, HALF_PLUS);
        assertEquals(Optional.of(new BigDecimal("0.500001")), Atr.wilder(bars, 2));
    }

    @Test
    void anExactHalfInASmoothingStepRoundsUp() {
        // period 2: first ATR = (0.500000 + 0.500000) / 2 = 0.500000;
        // then (0.500000 × 1 + 0.500001) / 2 = 0.5000005 -> HALF_UP 0.500001 (HALF_EVEN and HALF_DOWN give 0.500000)
        List<DailyBar> bars = List.of(B0, HALF, bar(2, "10.25", "9.75", "10.00"), bar(3, "10.2500005", "9.7499995", "10.00"));
        assertEquals(Optional.of(new BigDecimal("0.500001")), Atr.wilder(bars, 2));
    }
}
