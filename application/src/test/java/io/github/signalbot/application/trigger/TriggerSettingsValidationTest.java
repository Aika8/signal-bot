package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The price-move trigger refuses a zero, negative or missing threshold or window. */
class TriggerSettingsValidationTest {

    private static final BigDecimal PCT = new BigDecimal("0.03");
    private static final Duration WINDOW = Duration.ofMinutes(15);

    @Test
    void acceptsTheConfiguredValues() {
        TriggerSettings settings = new TriggerSettings(PCT, WINDOW);
        assertEquals(PCT, settings.priceMovePct());
        assertEquals(WINDOW, settings.priceWindow());
    }

    @Test
    void refusesZeroThreshold() {
        assertRefused(new BigDecimal("0"), WINDOW, "priceMovePct", "0");
    }

    @Test
    void refusesZeroThresholdWithScale() {
        assertRefused(new BigDecimal("0.00"), WINDOW, "priceMovePct", "0.00");
    }

    @Test
    void refusesNegativeThreshold() {
        assertRefused(new BigDecimal("-0.03"), WINDOW, "priceMovePct", "-0.03");
    }

    @Test
    void refusesMissingThreshold() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> new TriggerSettings(null, WINDOW));
        assertTrue(e.getMessage().contains("priceMovePct"), e.getMessage());
        assertTrue(e.getMessage().contains("null"), e.getMessage());
    }

    @Test
    void refusesZeroWindow() {
        assertRefused(PCT, Duration.ZERO, "priceWindow", Duration.ZERO.toString());
    }

    @Test
    void refusesNegativeWindow() {
        assertRefused(PCT, Duration.ofMinutes(-1), "priceWindow", Duration.ofMinutes(-1).toString());
    }

    @Test
    void refusesMissingWindow() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> new TriggerSettings(PCT, null));
        assertTrue(e.getMessage().contains("priceWindow"), e.getMessage());
        assertTrue(e.getMessage().contains("null"), e.getMessage());
    }

    @Test
    void acceptsTheSmallestPositiveValues() {
        TriggerSettings settings = new TriggerSettings(new BigDecimal("0.0001"), Duration.ofNanos(1));
        assertEquals(new BigDecimal("0.0001"), settings.priceMovePct());
    }

    private static void assertRefused(BigDecimal pct, Duration window, String field, String value) {
        IllegalArgumentException e =
                assertThrows(IllegalArgumentException.class, () -> new TriggerSettings(pct, window));
        assertTrue(e.getMessage().contains(field), e.getMessage());
        assertTrue(e.getMessage().contains(value), e.getMessage());
    }
}
