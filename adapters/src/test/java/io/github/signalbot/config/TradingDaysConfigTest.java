package io.github.signalbot.config;

import io.github.signalbot.application.calendar.TradingDays;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Trading-day windows above {@link TradingDays#MAX_TRADING_DAYS} fail at startup (issues #40, #42): the 14-day
 * horizon would silently cut them down. Values up to the maximum bind as before.
 */
class TradingDaysConfigTest {

    private static final String TRIGGER_PROPERTY = "signalbot.trigger.earnings-within-trading-days";
    private static final String RISK_PROPERTY = "signalbot.risk.earnings-blackout-trading-days";

    @ParameterizedTest
    @ValueSource(ints = {11, 14, 100, Integer.MAX_VALUE})
    void earningsWindowAboveTheMaximumIsRefused(int days) {
        assertRefused(() -> trigger(days), TRIGGER_PROPERTY, days);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 9, 10})
    void earningsWindowUpToTheMaximumIsAccepted(int days) {
        assertEquals(days, trigger(days).earningsWithinTradingDays());
    }

    @ParameterizedTest
    @ValueSource(ints = {11, 14, 100, Integer.MAX_VALUE})
    void blackoutAboveTheMaximumIsRefused(int days) {
        assertRefused(() -> new RiskProperties(days), RISK_PROPERTY, days);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 9, 10})
    void blackoutUpToTheMaximumIsAccepted(int days) {
        assertEquals(days, new RiskProperties(days).earningsBlackoutTradingDays());
    }

    private static TriggerProperties trigger(int earningsWithinTradingDays) {
        return new TriggerProperties(false, null, 0, 0, earningsWithinTradingDays, null, null);
    }

    private static void assertRefused(Executable construct, String property, int days) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, construct);
        String message = e.getMessage();
        assertTrue(message.contains(property), "message should name the property: " + message);
        assertTrue(message.contains(String.valueOf(TradingDays.MAX_TRADING_DAYS)),
                "message should name the maximum: " + message);
        assertTrue(message.contains(String.valueOf(days)), "message should name the value: " + message);
    }
}
