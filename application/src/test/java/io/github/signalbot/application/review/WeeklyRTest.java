package io.github.signalbot.application.review;

import io.github.signalbot.application.review.WeeklyR.ClosedTrade;
import io.github.signalbot.application.review.WeeklyR.Week;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeeklyRTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    /** An exit at the given Almaty wall-clock time. */
    private static ClosedTrade at(String almatyLocal, String r) {
        Instant exit = LocalDateTime.parse(almatyLocal).atZone(WeeklyR.ZONE).toInstant();
        return new ClosedTrade(exit, bd(r));
    }

    private static List<BigDecimal> rs(String... vs) {
        return Arrays.stream(vs).map(BigDecimal::new).toList();
    }

    @Test
    void sundayLateIsThatWeekMondayJustAfterMidnightIsTheNext() {
        // 2026-12-13 is a Sunday; in UTC both exits fall on Sunday, so a UTC grouping would merge them
        List<Week> weeks = WeeklyR.of(List.of(
                at("2026-12-13T23:30", "1"),
                at("2026-12-14T00:10", "-1")));

        assertEquals(2, weeks.size());
        assertEquals(LocalDate.of(2026, 12, 7), weeks.get(0).weekStart());
        assertEquals(1, weeks.get(0).n());
        assertEquals(bd("1.0000"), weeks.get(0).sumR());
        assertEquals(LocalDate.of(2026, 12, 14), weeks.get(1).weekStart());
        assertEquals(1, weeks.get(1).n());
        assertEquals(bd("-1.0000"), weeks.get(1).sumR());
    }

    @Test
    void eachWeekTakesItsNumbersFromExpectancyAndDrawdown() {
        // week of 2026-12-07: 1, -1, -1, 2, -1, -1, -1, 0.5 (DrawdownTest's backlog example)
        String[] week1 = {"1", "-1", "-1", "2", "-1", "-1", "-1", "0.5"};
        // week of 2026-12-14: 2, 0, -0.5
        String[] week2 = {"2", "0", "-0.5"};
        List<ClosedTrade> trades = new ArrayList<>();
        for (int i = 0; i < week1.length; i++) {
            trades.add(at("2026-12-08T1" + i + ":00", week1[i]));
        }
        for (int i = 0; i < week2.length; i++) {
            trades.add(at("2026-12-1" + (4 + i) + "T09:00", week2[i]));
        }

        List<Week> weeks = WeeklyR.of(trades);

        assertEquals(2, weeks.size());
        assertWeek(weeks.get(0), LocalDate.of(2026, 12, 7), rs(week1), bd("-1.5000"));
        assertWeek(weeks.get(1), LocalDate.of(2026, 12, 14), rs(week2), bd("1.5000"));
        assertEquals(bd("3.0000"), weeks.get(0).maxDrawdownR());
        assertEquals(3, weeks.get(0).longestLosingStreak());
    }

    private static void assertWeek(Week w, LocalDate start, List<BigDecimal> rs, BigDecimal sum) {
        Expectancy x = Expectancy.of(rs);
        Drawdown d = Drawdown.of(rs);
        assertEquals(start, w.weekStart());
        assertEquals(x.n(), w.n());
        assertEquals(x.winRate(), w.winRate());
        assertEquals(x.expectancy(), w.expectancy());
        assertEquals(sum, w.sumR());
        assertEquals(d.maxDrawdownR(), w.maxDrawdownR());
        assertEquals(d.longestLosingStreak(), w.longestLosingStreak());
    }

    @Test
    void tradesAreOrderedByExitWithinAWeekAndWeeksOldestFirst() {
        // given out of order; in exit order the week is -1, -1, 2 → drawdown 2, streak 2
        List<Week> weeks = WeeklyR.of(List.of(
                at("2026-12-16T10:00", "2"),
                at("2026-12-01T10:00", "0.5"),
                at("2026-12-14T10:00", "-1"),
                at("2026-12-15T10:00", "-1")));

        assertEquals(2, weeks.size());
        assertEquals(LocalDate.of(2026, 11, 30), weeks.get(0).weekStart());
        Week w = weeks.get(1);
        assertEquals(bd("2.0000"), w.maxDrawdownR());
        assertEquals(2, w.longestLosingStreak());
        assertEquals(bd("0.0000"), w.sumR());
    }

    @Test
    void drawdownAndStreakFollowExitOrderNotInputOrder() {
        // input order 2, -1, -1 would give drawdown 2, streak 2; exit order -1, 2, -1 gives drawdown 1, streak 1
        List<Week> weeks = WeeklyR.of(List.of(
                at("2026-12-15T11:00", "2"),
                at("2026-12-15T10:00", "-1"),
                at("2026-12-15T12:00", "-1")));

        assertEquals(1, weeks.size());
        Week w = weeks.get(0);
        assertEquals(bd("1.0000"), w.maxDrawdownR());
        assertEquals(1, w.longestLosingStreak());
        assertEquals(Drawdown.of(rs("-1", "2", "-1")).maxDrawdownR(), w.maxDrawdownR());
    }

    @Test
    void isoWeekAcrossTheYearEnd() {
        // 2027-01-01 is a Friday: ISO week 53 of 2026, which starts Monday 2026-12-28
        List<Week> weeks = WeeklyR.of(List.of(
                at("2026-12-28T00:00", "1"),
                at("2027-01-03T23:59", "1")));

        assertEquals(1, weeks.size());
        assertEquals(LocalDate.of(2026, 12, 28), weeks.get(0).weekStart());
        assertEquals(2, weeks.get(0).n());
    }

    @Test
    void noTradesGiveNoWeeks() {
        assertTrue(WeeklyR.of(List.of()).isEmpty());
    }

    @Test
    void nullsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> WeeklyR.of(null));
        assertThrows(IllegalArgumentException.class,
                () -> WeeklyR.of(Arrays.asList((ClosedTrade) null)));
        assertThrows(IllegalArgumentException.class,
                () -> WeeklyR.of(List.of(new ClosedTrade(null, bd("1")))));
        assertThrows(IllegalArgumentException.class,
                () -> WeeklyR.of(List.of(new ClosedTrade(Instant.EPOCH, null))));
    }
}
