package io.github.signalbot.application.calendar;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link TradingDays#MAX_TRADING_DAYS} is exactly the most trading days the 14-day horizon can hold: a window of that
 * size reaches every weekday inside the horizon, a smaller one does not always, and a wider one adds nothing.
 */
class TradingDaysHorizonTest {

    /** A Monday; the seven days from it cover every weekday as a starting point. */
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 7);

    @Test
    void maximumIsTen() {
        assertEquals(10, TradingDays.MAX_TRADING_DAYS);
    }

    @Test
    void maximumWindowReachesEveryWeekdayInsideTheHorizon() {
        for (int start = 0; start < 7; start++) {
            LocalDate from = MONDAY.plusDays(start);
            for (int ahead = 0; ahead <= 14; ahead++) {
                LocalDate target = from.plusDays(ahead);
                if (TradingDays.isTradingDay(target)) {
                    assertTrue(TradingDays.withinTradingDays(from, target, TradingDays.MAX_TRADING_DAYS),
                            from + " -> " + target);
                }
            }
        }
    }

    @Test
    void oneLessThanTheMaximumMissesTheLastHorizonDayFromAWeekday() {
        LocalDate from = MONDAY;
        LocalDate lastHorizonDay = from.plusDays(14);
        assertTrue(TradingDays.isTradingDay(lastHorizonDay));
        assertFalse(TradingDays.withinTradingDays(from, lastHorizonDay, TradingDays.MAX_TRADING_DAYS - 1));
    }

    @Test
    void aWiderWindowAddsNothingBeyondTheMaximum() {
        for (int start = 0; start < 7; start++) {
            LocalDate from = MONDAY.plusDays(start);
            for (int ahead = 0; ahead <= 20; ahead++) {
                LocalDate target = from.plusDays(ahead);
                assertEquals(TradingDays.withinTradingDays(from, target, TradingDays.MAX_TRADING_DAYS),
                        TradingDays.withinTradingDays(from, target, 50), from + " -> " + target);
            }
        }
    }
}
