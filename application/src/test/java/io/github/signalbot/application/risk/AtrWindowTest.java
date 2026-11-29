package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AtrWindowTest {

    private static final LocalDate START = LocalDate.of(2026, 1, 5);

    /** A bar around 100 whose high-low range is {@code range}; close at the low so ranges stay the true ranges. */
    private static DailyBar bar(int day, String range) {
        BigDecimal low = new BigDecimal("100");
        BigDecimal high = low.add(new BigDecimal(range));
        return new DailyBar(START.plusDays(day), low, high, low, low, 1_000L);
    }

    private static List<DailyBar> bars(int count, String range) {
        List<DailyBar> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(bar(i, range));
        }
        return list;
    }

    @Test
    void windowIsThirtyBarsOfAtrFourteen() {
        assertEquals(30, AtrWindow.BARS);
        assertEquals(14, AtrWindow.PERIOD);
    }

    @Test
    void equalsWilderFourteenOverExactlyThirtyBars() {
        List<DailyBar> thirty = new ArrayList<>(bars(15, "1"));
        for (int i = 15; i < 30; i++) {
            thirty.add(bar(i, i % 2 == 0 ? "3" : "2"));
        }
        assertEquals(Atr.wilder(thirty, 14), AtrWindow.atr(thirty));
    }

    @Test
    void ignoresBarsOlderThanTheLastThirty() {
        // 20 old bars with a huge range, then 30 calm ones: the old bars must not move the ATR.
        List<DailyBar> history = new ArrayList<>(bars(20, "50"));
        for (int i = 20; i < 50; i++) {
            history.add(bar(i, "1"));
        }
        List<DailyBar> lastThirty = history.subList(20, 50);

        Optional<BigDecimal> windowed = AtrWindow.atr(history);

        assertEquals(Atr.wilder(lastThirty, 14), windowed);
        assertEquals(0, windowed.orElseThrow().compareTo(BigDecimal.ONE), "calm window ATR is 1, was " + windowed);
        assertNotEquals(Atr.wilder(history, 14), windowed, "the full history would give another ATR");
    }

    @Test
    void fewerThanFifteenBarsGivesNoAtr() {
        assertEquals(Optional.empty(), AtrWindow.atr(bars(14, "1")));
        assertEquals(Optional.empty(), AtrWindow.atr(List.of()));
    }

    @Test
    void fifteenToThirtyBarsAreUsedWhole() {
        List<DailyBar> twenty = bars(20, "2");
        assertEquals(Atr.wilder(twenty, 14), AtrWindow.atr(twenty));
    }
}
