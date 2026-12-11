package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The dispatch debouncer refuses a zero, negative or missing window. */
class DebouncerWindowValidationTest {

    @Test
    void acceptsTheConfiguredWindow() {
        // application.yml: debounce-minutes: 10
        Debouncer debouncer = new Debouncer(Duration.ofMinutes(10));
        Instant t0 = Instant.parse("2026-12-11T10:00:00Z");
        assertTrue(debouncer.tryDispatch("AAPL", t0));
        assertFalse(debouncer.tryDispatch("AAPL", t0.plusSeconds(60)));
    }

    @Test
    void refusesZeroWindow() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Debouncer(Duration.ZERO));
        assertTrue(e.getMessage().contains("window"), e.getMessage());
        assertTrue(e.getMessage().contains(Duration.ZERO.toString()), e.getMessage());
    }

    @Test
    void refusesNegativeWindow() {
        Duration negative = Duration.ofMinutes(-1);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Debouncer(negative));
        assertTrue(e.getMessage().contains("window"), e.getMessage());
        assertTrue(e.getMessage().contains(negative.toString()), e.getMessage());
    }

    @Test
    void refusesMissingWindow() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> new Debouncer(null));
        assertTrue(e.getMessage().contains("window"), e.getMessage());
        assertTrue(e.getMessage().contains("null"), e.getMessage());
    }
}
