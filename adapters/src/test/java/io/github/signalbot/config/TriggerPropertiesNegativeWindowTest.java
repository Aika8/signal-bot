package io.github.signalbot.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A negative T3 earnings window fails at startup (issue #470): it would make every date, today included, fall
 * outside the window and silently switch T3 off while the config looks set. 0 up to the maximum binds as before.
 */
class TriggerPropertiesNegativeWindowTest {

    private static final String PROPERTY = "signalbot.trigger.earnings-within-trading-days";

    @ParameterizedTest
    @ValueSource(ints = {-1, -2, -10, Integer.MIN_VALUE})
    void negativeEarningsWindowIsRefused(int days) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> trigger(days));
        String message = e.getMessage();
        assertTrue(message.contains(PROPERTY), "message should name the property: " + message);
        assertTrue(message.contains(String.valueOf(days)), "message should name the value: " + message);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 5, 10})
    void earningsWindowFromZeroToTheMaximumIsAccepted(int days) {
        assertEquals(days, trigger(days).earningsWithinTradingDays());
    }

    private static TriggerProperties trigger(int earningsWithinTradingDays) {
        return new TriggerProperties(false, null, 0, 0, earningsWithinTradingDays, null, null);
    }
}
