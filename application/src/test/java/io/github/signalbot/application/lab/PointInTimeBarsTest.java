package io.github.signalbot.application.lab;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SB-508: a backtest rule sees the bars up to its day and never one after it. */
class PointInTimeBarsTest {

    private static final LocalDate MON = LocalDate.of(2026, 11, 2);
    private static final LocalDate TUE = MON.plusDays(1);
    private static final LocalDate WED = MON.plusDays(2);
    private static final LocalDate THU = MON.plusDays(3);

    private static DailyBar bar(LocalDate date, String close) {
        BigDecimal c = new BigDecimal(close);
        return new DailyBar(date, c, c.add(BigDecimal.ONE), c.subtract(BigDecimal.ONE), c, 1000);
    }

    private final DailyBar mon = bar(MON, "100");
    private final DailyBar tue = bar(TUE, "101");
    private final DailyBar thu = bar(THU, "103");
    private final PointInTimeBars series = new PointInTimeBars(List.of(mon, tue, thu));

    @Test
    void viewHoldsTheBarsUpToAndIncludingAsOfOldestFirst() {
        assertEquals(List.of(mon, tue), series.view(TUE).bars());
        assertEquals(List.of(mon, tue), series.view(WED).bars());
        assertEquals(List.of(mon, tue, thu), series.view(THU).bars());
        assertEquals(List.of(mon, tue, thu), series.view(THU.plusDays(10)).bars());
        assertTrue(series.view(MON.minusDays(1)).bars().isEmpty());
    }

    @Test
    void viewBarsAreUnmodifiable() {
        List<DailyBar> bars = series.view(THU).bars();
        assertThrows(UnsupportedOperationException.class, () -> bars.add(bar(THU.plusDays(1), "104")));
        assertThrows(UnsupportedOperationException.class, () -> bars.remove(0));
    }

    @Test
    void changingTheSourceListLaterDoesNotChangeTheSeries() {
        java.util.ArrayList<DailyBar> source = new java.util.ArrayList<>(List.of(mon, tue));
        PointInTimeBars copy = new PointInTimeBars(source);
        source.add(thu);
        assertEquals(List.of(mon, tue), copy.view(THU).bars());
    }

    @Test
    void onReturnsTheBarOfThatDate() {
        PointInTimeBars.BarView view = series.view(THU);
        assertSame(mon, view.on(MON));
        assertSame(tue, view.on(TUE));
        assertSame(thu, view.on(THU));
        assertEquals(THU, view.asOf());
    }

    @Test
    void onAfterAsOfIsRefusedNamingBothDates() {
        PointInTimeBars.BarView view = series.view(TUE);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> view.on(THU));
        assertTrue(e.getMessage().contains(THU.toString()), e.getMessage());
        assertTrue(e.getMessage().contains(TUE.toString()), e.getMessage());
    }

    @Test
    void onAfterAsOfIsRefusedEvenWhenNoBarExistsThatDay() {
        PointInTimeBars.BarView view = series.view(TUE);
        assertThrows(IllegalStateException.class, () -> view.on(WED));
    }

    @Test
    void onADayWithoutABarIsAnError() {
        PointInTimeBars.BarView view = series.view(THU);
        assertThrows(IllegalArgumentException.class, () -> view.on(WED));
        assertThrows(IllegalArgumentException.class, () -> view.on(MON.minusDays(1)));
    }

    @Test
    void unsortedBarsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new PointInTimeBars(List.of(tue, mon)));
        assertThrows(IllegalArgumentException.class, () -> new PointInTimeBars(List.of(mon, thu, tue)));
    }

    @Test
    void duplicateDatesAreRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new PointInTimeBars(List.of(mon, tue, bar(TUE, "102"))));
        assertTrue(e.getMessage().contains(TUE.toString()), e.getMessage());
    }

    @Test
    void anEmptySeriesGivesEmptyViews() {
        assertTrue(new PointInTimeBars(List.of()).view(THU).bars().isEmpty());
    }
}
