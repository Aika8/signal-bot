package io.github.signalbot.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link RiskProperties} refuses a negative earnings blackout instead of silently switching it off (D-006, D-001,
 * D-011); {@code 0} stays the explicit "off".
 */
class RiskPropertiesValidationTest {

    private static final String PROPERTY = "signalbot.risk.earnings-blackout-trading-days";

    @ParameterizedTest
    @ValueSource(ints = {-1, -2, Integer.MIN_VALUE})
    void negativeBlackoutIsRefused(int days) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new RiskProperties(days));
        assertTrue(e.getMessage().contains(PROPERTY), "message should name the property: " + e.getMessage());
        assertTrue(e.getMessage().contains(String.valueOf(days)), "message should name the value: " + e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 9})
    void zeroAndPositiveBlackoutsAreAccepted(int days) {
        assertEquals(days, new RiskProperties(days).earningsBlackoutTradingDays());
    }

    @Test
    void blackoutOffIsZero() {
        assertEquals(0, RiskProperties.blackoutOff().earningsBlackoutTradingDays());
    }
}
