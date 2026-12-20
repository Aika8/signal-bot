package io.github.signalbot.application.lab;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AUTO-20261130-12: the binary-search cut of {@code view} returns exactly the bars the linear scan returned. */
class PointInTimeBarsViewSearchTest {

    private static final LocalDate START = LocalDate.of(2026, 11, 2);

    private static DailyBar bar(LocalDate date) {
        BigDecimal c = new BigDecimal("100");
        return new DailyBar(date, c, c.add(BigDecimal.ONE), c.subtract(BigDecimal.ONE), c, 1000);
    }

    /** Bars every other day, so there are gaps between bar dates. */
    private static List<DailyBar> everyOtherDay(int count) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            bars.add(bar(START.plusDays(2L * i)));
        }
        return bars;
    }

    /** The behaviour before the change: everything up to and including {@code asOf}. */
    private static List<DailyBar> linearReference(List<DailyBar> bars, LocalDate asOf) {
        List<DailyBar> expected = new ArrayList<>();
        for (DailyBar bar : bars) {
            if (!bar.date().isAfter(asOf)) {
                expected.add(bar);
            }
        }
        return expected;
    }

    @Test
    void beforeTheFirstBarTheViewIsEmpty() {
        List<DailyBar> bars = everyOtherDay(5);
        assertTrue(new PointInTimeBars(bars).view(START.minusDays(1)).bars().isEmpty());
    }

    @Test
    void onABarDateTheViewEndsWithThatBar() {
        List<DailyBar> bars = everyOtherDay(5);
        PointInTimeBars series = new PointInTimeBars(bars);
        assertEquals(bars.subList(0, 1), series.view(START).bars());
        assertEquals(bars.subList(0, 3), series.view(START.plusDays(4)).bars());
        assertEquals(bars, series.view(START.plusDays(8)).bars());
    }

    @Test
    void betweenTwoBarDatesTheViewEndsWithTheEarlierBar() {
        List<DailyBar> bars = everyOtherDay(5);
        assertEquals(bars.subList(0, 2), new PointInTimeBars(bars).view(START.plusDays(3)).bars());
    }

    @Test
    void afterTheLastBarTheViewHoldsEveryBar() {
        List<DailyBar> bars = everyOtherDay(5);
        assertEquals(bars, new PointInTimeBars(bars).view(START.plusDays(100)).bars());
    }

    @Test
    void anEmptySeriesGivesAnEmptyView() {
        assertTrue(new PointInTimeBars(List.of()).view(START).bars().isEmpty());
    }

    @Test
    void everyAsOfMatchesTheLinearScanForSeriesOfManySizes() {
        for (int count = 0; count <= 9; count++) {
            List<DailyBar> bars = everyOtherDay(count);
            PointInTimeBars series = new PointInTimeBars(bars);
            for (int day = -2; day <= 2 * count + 2; day++) {
                LocalDate asOf = START.plusDays(day);
                assertEquals(linearReference(bars, asOf), series.view(asOf).bars(),
                        "count=" + count + ", asOf=" + asOf);
            }
        }
    }
}
