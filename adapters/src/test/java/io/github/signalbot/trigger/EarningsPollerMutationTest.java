package io.github.signalbot.trigger;

import io.github.signalbot.application.calendar.TradingDays;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SB-709: tests that kill hand-made mutants of the trading-day rule ({@code TradingDays.withinTradingDays}),
 * called through {@link EarningsPoller#withinTradingDays} so that the delegation is guarded too.
 * See {@code docs/backlog/reports/SB-709.md}. Reference fortnight: Mon 2026-10-19 … Tue 2026-11-03.
 */
class EarningsPollerMutationTest {

    private static final LocalDate MON = LocalDate.of(2026, 10, 19);
    private static final LocalDate THU = LocalDate.of(2026, 10, 22);
    private static final LocalDate FRI = LocalDate.of(2026, 10, 23);
    private static final LocalDate SAT = LocalDate.of(2026, 10, 24);
    private static final LocalDate SUN = LocalDate.of(2026, 10, 25);
    private static final LocalDate NEXT_MON = LocalDate.of(2026, 10, 26);
    private static final LocalDate NEXT_TUE = LocalDate.of(2026, 10, 27);

    @Test
    void theSameDayIsWithinWithMaxZeroOnEveryDayOfTheWeek() {
        for (int i = 0; i < 7; i++) {
            LocalDate day = MON.plusDays(i);
            assertTrue(EarningsPoller.withinTradingDays(day, day, 0), day.getDayOfWeek().toString());
        }
    }

    @Test
    void theNextTradingDayNeedsExactlyOneFromEveryWeekday() {
        for (int i = 0; i < 5; i++) {
            LocalDate from = MON.plusDays(i);
            LocalDate next = from.getDayOfWeek() == DayOfWeek.FRIDAY ? from.plusDays(3) : from.plusDays(1);
            assertTrue(EarningsPoller.withinTradingDays(from, next, 1), from.getDayOfWeek() + " max 1");
            assertFalse(EarningsPoller.withinTradingDays(from, next, 0), from.getDayOfWeek() + " max 0");
        }
    }

    @Test
    void nineTradingDaysFromMondayToTheFollowingFriday() {
        LocalDate fridayAfter = LocalDate.of(2026, 10, 30);
        assertTrue(EarningsPoller.withinTradingDays(MON, fridayAfter, 9));
        assertFalse(EarningsPoller.withinTradingDays(MON, fridayAfter, 8));
    }

    @Test
    void weekendTargetsAreNeverWithinEvenWithALargeMax() {
        for (LocalDate from = MON; from.isBefore(SAT); from = from.plusDays(1)) {
            assertFalse(EarningsPoller.withinTradingDays(from, SAT, 14), from + " -> Saturday");
            assertFalse(EarningsPoller.withinTradingDays(from, SUN, 14), from + " -> Sunday");
        }
        assertFalse(EarningsPoller.withinTradingDays(SAT, SUN, 14), "Saturday -> Sunday");
    }

    @Test
    void fromAWeekendDayTheFollowingMondayIsOneTradingDay() {
        assertTrue(EarningsPoller.withinTradingDays(SAT, NEXT_MON, 1));
        assertFalse(EarningsPoller.withinTradingDays(SAT, NEXT_MON, 0));
        assertTrue(EarningsPoller.withinTradingDays(SUN, NEXT_MON, 1));
        assertFalse(EarningsPoller.withinTradingDays(SUN, NEXT_MON, 0));
    }

    @Test
    void theHorizonIsFourteenCalendarDaysInclusive() {
        // Mon + 14 = Mon 2026-11-02 (10 trading days later), Mon + 15 = Tue 2026-11-03 (11 trading days later).
        assertTrue(EarningsPoller.withinTradingDays(MON, MON.plusDays(14), 10));
        assertTrue(EarningsPoller.withinTradingDays(MON, MON.plusDays(14), 100));
        assertFalse(EarningsPoller.withinTradingDays(MON, MON.plusDays(14), 9));
        assertFalse(EarningsPoller.withinTradingDays(MON, MON.plusDays(15), 11));
        assertFalse(EarningsPoller.withinTradingDays(MON, MON.plusDays(15), 100));
    }

    @Test
    void pastTargetsAreNeverWithinEvenWithALargeMax() {
        for (int i = 1; i <= 7; i++) {
            assertFalse(EarningsPoller.withinTradingDays(THU, THU.minusDays(i), 100), "Thursday - " + i);
        }
    }

    @Test
    void theDelegationKeepsTheArgumentOrder() {
        assertTrue(EarningsPoller.withinTradingDays(THU, FRI, 1));
        assertFalse(EarningsPoller.withinTradingDays(FRI, THU, 1));
    }

    @Test
    void theDelegationPassesMaxUnchanged() {
        // Tue 2026-10-27 is the third trading day after Thu 2026-10-22.
        assertFalse(EarningsPoller.withinTradingDays(THU, NEXT_TUE, 2));
        assertTrue(EarningsPoller.withinTradingDays(THU, NEXT_TUE, 3));
    }

    @Test
    void theDelegationAgreesWithTheRuleOverAFortnight() {
        for (int f = 0; f < 7; f++) {
            LocalDate from = MON.plusDays(f);
            for (int t = -2; t <= 16; t++) {
                LocalDate target = from.plusDays(t);
                for (int max = 0; max <= 11; max++) {
                    assertEquals(
                            TradingDays.withinTradingDays(from, target, max),
                            EarningsPoller.withinTradingDays(from, target, max),
                            from + " -> " + target + " max " + max);
                }
            }
        }
    }
}
