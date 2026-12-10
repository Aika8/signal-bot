package io.github.signalbot.config;

import io.github.signalbot.execution.ExecutionMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static io.github.signalbot.execution.ExecutionMode.AUTO;
import static io.github.signalbot.execution.ExecutionMode.MANUAL;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ExecutionProperties} refuses values that would leave the execution loop silently half-on, naming the
 * property (D-001, D-011).
 */
class ExecutionPropertiesValidationTest {

    private static final Duration PT30M = Duration.ofMinutes(30);
    private static final Duration PT30S = Duration.ofSeconds(30);
    private static final Duration PT60S = Duration.ofSeconds(60);

    private static IllegalArgumentException assertRefused(String property, Runnable construction) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, construction::run);
        assertTrue(e.getMessage().contains(property), "message should name " + property + ": " + e.getMessage());
        return e;
    }

    @Test
    void autoWithDelayLongerThanTimeoutIsRefused() {
        IllegalArgumentException e = assertRefused("signalbot.execution.auto-fill-delay",
                () -> new ExecutionProperties(AUTO, PT30S, PT60S, 15000));
        assertTrue(e.getMessage().contains("signalbot.execution.timeout"),
                "message should name the timeout too: " + e.getMessage());
    }

    @Test
    void manualWithDelayLongerThanTimeoutIsAccepted() {
        assertDoesNotThrow(() -> new ExecutionProperties(MANUAL, PT30S, PT60S, 15000));
    }

    @Test
    void autoWithDelayEqualToTimeoutIsAccepted() {
        assertDoesNotThrow(() -> new ExecutionProperties(AUTO, PT60S, PT60S, 15000));
    }

    @ParameterizedTest
    @EnumSource(ExecutionMode.class)
    void applicationYmlAndTestValuesAreAccepted(ExecutionMode mode) {
        assertDoesNotThrow(() -> new ExecutionProperties(mode, PT30M, PT60S, 15000));
    }

    @Test
    void nullModeIsRefused() {
        assertRefused("signalbot.execution.mode", () -> new ExecutionProperties(null, PT30M, PT60S, 15000));
    }

    @Test
    void nullTimeoutIsRefused() {
        assertRefused("signalbot.execution.timeout", () -> new ExecutionProperties(MANUAL, null, PT60S, 15000));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void nonPositiveTimeoutIsRefused(long seconds) {
        assertRefused("signalbot.execution.timeout",
                () -> new ExecutionProperties(MANUAL, Duration.ofSeconds(seconds), PT60S, 15000));
    }

    @Test
    void nullDelayIsRefused() {
        assertRefused("signalbot.execution.auto-fill-delay",
                () -> new ExecutionProperties(MANUAL, PT30M, null, 15000));
    }

    @Test
    void negativeDelayIsRefused() {
        assertRefused("signalbot.execution.auto-fill-delay",
                () -> new ExecutionProperties(AUTO, PT30M, Duration.ofSeconds(-1), 15000));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void nonPositiveSweepIsRefused(long sweepMs) {
        assertRefused("signalbot.execution.sweep-ms", () -> new ExecutionProperties(MANUAL, PT30M, PT60S, sweepMs));
    }
}
