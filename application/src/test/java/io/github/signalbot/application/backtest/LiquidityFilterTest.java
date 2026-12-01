package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-002: the universe's liquidity filter on the raw series, past sessions only (D-010 §5). */
class LiquidityFilterTest {

    private static final LocalDate FIRST = LocalDate.of(2026, 1, 5);

    private static DailyBar bar(LocalDate date, String close, long volume) {
        BigDecimal c = new BigDecimal(close);
        return new DailyBar(date, c, c, c, c, volume);
    }

    /** {@code sessionsBefore} bars at close × volume, then day D (the last date) at {@code closeOfD}. */
    private static List<DailyBar> series(int sessionsBefore, String close, long volume, String closeOfD, long volumeOfD) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < sessionsBefore; i++) {
            bars.add(bar(FIRST.plusDays(i), close, volume));
        }
        bars.add(bar(dayAfter(sessionsBefore), closeOfD, volumeOfD));
        return bars;
    }

    private static LocalDate dayAfter(int sessionsBefore) {
        return FIRST.plusDays(sessionsBefore);
    }

    private static boolean passes(List<DailyBar> raw, LocalDate day) {
        return LiquidityFilter.passes(new PointInTimeBars(raw).view(day));
    }

    @Test
    void startingValuesAreTheOnesOfD010() {
        assertEquals(0, new BigDecimal("5").compareTo(LiquidityFilter.MIN_RAW_CLOSE_USD));
        assertEquals(0, new BigDecimal("20000000").compareTo(LiquidityFilter.MIN_ADV_USD));
        assertEquals(20, LiquidityFilter.ADV_SESSIONS);
    }

    @Test
    void rawCloseOfDayBelowFiveFailsAndFivePasses() {
        // 20 sessions before D at 10 USD × 3 000 000 shares = 30 M per session: ADV is not the limit here
        LocalDate d = dayAfter(20);
        assertFalse(passes(series(20, "10", 3_000_000, "4.99", 1), d));
        assertTrue(passes(series(20, "10", 3_000_000, "5.00", 1), d));
    }

    @Test
    void anAdjustedCloseBelowFiveWithARawCloseAboveFivePasses() {
        // a later 2-for-1 split halves the adjusted history: adjusted close of D 2.60, raw close 5.20
        LocalDate d = dayAfter(20);
        List<DailyBar> adjusted = series(20, "5", 6_000_000, "2.60", 1);
        List<DailyBar> raw = series(20, "10", 3_000_000, "5.20", 1);
        assertTrue(new PriceScale(adjusted, raw).scale(d).compareTo(new BigDecimal("2")) == 0);
        assertTrue(passes(raw, d));
    }

    @Test
    void averageDollarVolumeOfTheTwentySessionsBeforeDayAt19_99MillionFailsAnd20MillionPasses() {
        LocalDate d = dayAfter(20);
        // 10 USD × 1 999 000 = 19 990 000 per session, average 19.99 M
        assertFalse(passes(series(20, "10", 1_999_000, "10", 1), d));
        // 10 USD × 2 000 000 = 20 000 000 per session, average 20 M exactly
        assertTrue(passes(series(20, "10", 2_000_000, "10", 1), d));
    }

    @Test
    void averageIsOverRawCloseTimesRawVolumeOfEachSession() {
        // 10 sessions at 8 USD × 2 000 000 = 16 M and 10 at 12 USD × 2 000 000 = 24 M: average 20 M → passes
        List<DailyBar> raw = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            raw.add(bar(FIRST.plusDays(i), i < 10 ? "8" : "12", 2_000_000));
        }
        raw.add(bar(dayAfter(20), "10", 1));
        assertTrue(passes(raw, dayAfter(20)));
        // one session 1 share lower: 24 M − 12 USD, average 19 999 999.40 → fails
        raw.set(19, bar(FIRST.plusDays(19), "12", 1_999_999));
        assertFalse(passes(raw, dayAfter(20)));
    }

    @Test
    void onlyTheTwentyMostRecentSessionsBeforeDayCount() {
        // an older 21st session with no volume does not drag the average down
        List<DailyBar> raw = new ArrayList<>(series(21, "10", 2_000_000, "10", 1));
        raw.set(0, bar(FIRST, "10", 0));
        assertTrue(passes(raw, dayAfter(21)));
        // the same zero session inside the window does: 19 × 20 M / 20 = 19 M
        raw.set(1, bar(FIRST.plusDays(1), "10", 0));
        assertFalse(passes(raw, dayAfter(21)));
    }

    @Test
    void fewerThanTwentySessionsBeforeDayFails() {
        // 19 sessions at 100 M each: plenty of volume, too short a history
        assertFalse(passes(series(19, "10", 10_000_000, "10", 1), dayAfter(19)));
        assertTrue(passes(series(20, "10", 10_000_000, "10", 1), dayAfter(20)));
    }

    @Test
    void aHugeVolumeOnDayItselfChangesNothing() {
        LocalDate d = dayAfter(20);
        // 19.99 M before D fails, whatever D trades
        assertFalse(passes(series(20, "10", 1_999_000, "10", 1), d));
        assertFalse(passes(series(20, "10", 1_999_000, "10", Long.MAX_VALUE / 100), d));
        // and 20 M before D passes with no volume on D
        assertTrue(passes(series(20, "10", 2_000_000, "10", 0), d));
    }

    @Test
    void noBarOnDayFails() {
        List<DailyBar> raw = series(20, "10", 2_000_000, "10", 1);
        assertFalse(passes(raw, dayAfter(21)));
    }

    @Test
    void noBarAfterDayIsRead() {
        LocalDate d = dayAfter(20);
        List<DailyBar> upToD = series(20, "10", 1_999_000, "4.99", 1);
        List<DailyBar> withFuture = new ArrayList<>(upToD);
        // after D: a price far above 5 and an enormous volume — both would flip the result if read
        for (int i = 1; i <= 30; i++) {
            withFuture.add(bar(d.plusDays(i), "1000", 1_000_000_000));
        }
        assertFalse(passes(upToD, d));
        assertFalse(passes(withFuture, d));

        List<DailyBar> passingUpToD = series(20, "10", 2_000_000, "10", 1);
        List<DailyBar> passingWithFuture = new ArrayList<>(passingUpToD);
        for (int i = 1; i <= 30; i++) {
            passingWithFuture.add(bar(d.plusDays(i), "0.01", 0));
        }
        assertTrue(passes(passingUpToD, d));
        assertTrue(passes(passingWithFuture, d));
    }
}
