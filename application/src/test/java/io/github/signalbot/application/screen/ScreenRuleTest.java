package io.github.signalbot.application.screen;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenRuleTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 2);
    private static final BigDecimal MAX = new BigDecimal("250");

    private static DailyBar bar(int i, String high, String low, String close, long volume) {
        return new DailyBar(DAY.plusDays(i), new BigDecimal(close), new BigDecimal(high), new BigDecimal(low),
                new BigDecimal(close), volume);
    }

    /** n bars at high/low/close scaled by {@code k}; every TR = 2k, so ATR = 2k. */
    private static List<DailyBar> flat(int n, BigDecimal k) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            bars.add(bar(i, k.multiply(new BigDecimal("101")).toPlainString(),
                    k.multiply(new BigDecimal("99")).toPlainString(),
                    k.multiply(new BigDecimal("100")).toPlainString(), 1_000_000));
        }
        return bars;
    }

    @Test
    void barsIsTheScreenersRequest() {
        assertEquals(60, ScreenRule.BARS);
    }

    @Test
    void atrPercentIsWilderAtrOverTheLastCloseOfTheSameBars() {
        // 15 bars TR=2 (101-99) => ATR(14)=2; a 16th bar 108/92 close 96: TR=max(16,|108-100|,|92-100|)=16
        // => ATR=(2*13+16)/14=3; last close 96 => 3/96 = 0.031250 => 3.125 % => 3.13 (HALF_UP)
        List<DailyBar> bars = new ArrayList<>(flat(15, BigDecimal.ONE));
        bars.add(bar(15, "108", "92", "96", 1_000_000));
        assertEquals(new BigDecimal("3.13"), ScreenRule.atrPercent(bars));
    }

    @Test
    void atrPercentIsScaleFree() {
        // the same series halved (a 2:1 split adjustment): ATR 1, last close 50 => still 2.00 %
        assertEquals(new BigDecimal("2.00"), ScreenRule.atrPercent(flat(15, BigDecimal.ONE)));
        assertEquals(new BigDecimal("2.00"), ScreenRule.atrPercent(flat(15, new BigDecimal("0.5"))));
    }

    @Test
    void atrPercentAgainstAReferencePrice() {
        // ATR 2 over 250 => 0.80 %
        assertEquals(new BigDecimal("0.80"), ScreenRule.atrPercent(flat(15, BigDecimal.ONE), new BigDecimal("250")));
        assertThrows(IllegalArgumentException.class, () -> ScreenRule.atrPercent(flat(15, BigDecimal.ONE), null));
        assertThrows(IllegalArgumentException.class,
                () -> ScreenRule.atrPercent(flat(15, BigDecimal.ONE), BigDecimal.ZERO));
    }

    @Test
    void tooFewBarsIsNoAtr() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ScreenRule.atrPercent(flat(14, BigDecimal.ONE)));
        assertEquals("no ATR (14 bars)", e.getMessage());
        assertThrows(IllegalStateException.class, () -> ScreenRule.atrPercent(List.of()));
    }

    @Test
    void zeroLastCloseIsRefused() {
        List<DailyBar> bars = new ArrayList<>(flat(15, BigDecimal.ONE));
        bars.add(bar(15, "1", "0", "0", 1_000_000));
        assertThrows(IllegalArgumentException.class, () -> ScreenRule.atrPercent(bars));
    }

    @Test
    void advMillionsIsTheMeanVolumeInMillionsOfShares() {
        // (4 000 000 + 6 000 001) / 2 = 5 000 000.5 => 5 000 001 shares (HALF_UP) => 5.00 M
        assertEquals(new BigDecimal("5.00"),
                ScreenRule.advMillions(List.of(bar(0, "1", "1", "1", 4_000_000), bar(1, "1", "1", "1", 6_000_001))));
        // 12 345 678 => 12.35 M
        assertEquals(new BigDecimal("12.35"), ScreenRule.advMillions(List.of(bar(0, "1", "1", "1", 12_345_678))));
        assertEquals(0, ScreenRule.advMillions(List.of()).signum());
    }

    @Test
    void passHasInclusiveBounds() {
        assertTrue(ScreenRule.pass(new BigDecimal("250"), new BigDecimal("5"), new BigDecimal("2.0"), MAX));
        assertTrue(ScreenRule.pass(new BigDecimal("100"), new BigDecimal("5.00"), new BigDecimal("4.00"), MAX));
    }

    @Test
    void passFailsOnEachBrokenCondition() {
        assertFalse(ScreenRule.pass(new BigDecimal("250.01"), new BigDecimal("10"), new BigDecimal("3"), MAX));
        assertFalse(ScreenRule.pass(new BigDecimal("100"), new BigDecimal("4.99"), new BigDecimal("3"), MAX));
        assertFalse(ScreenRule.pass(new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("1.99"), MAX));
        assertFalse(ScreenRule.pass(new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("4.01"), MAX));
    }
}
