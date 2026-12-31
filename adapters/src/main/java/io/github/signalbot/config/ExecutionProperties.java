package io.github.signalbot.config;

import io.github.signalbot.execution.ExecutionMode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.time.Duration;

/**
 * Execution/confirmation settings.
 *
 * <p>Values that would leave the execution loop silently half-on are refused at start-up, naming the property
 * (D-001, D-011). In AUTO mode the sweeper expires a PENDING row at {@code timeout} before it can auto-fill, so an
 * {@code autoFillDelay} strictly longer than {@code timeout} would make every AUTO execution EXPIRE; at equality the
 * sweep fills, so equality is accepted.
 *
 * @param mode          MANUAL (operator confirms) or AUTO (auto-fill after {@code autoFillDelay})
 * @param timeout       a PENDING execution older than this becomes EXPIRED
 * @param autoFillDelay in AUTO mode, how long before a PENDING execution auto-fills at last price
 * @param sweepMs       how often the sweeper runs (ms)
 * @param exitReminder  in MANUAL mode, how often an unconfirmed protective exit is prompted again (D-013)
 */
@ConfigurationProperties(prefix = "signalbot.execution")
public record ExecutionProperties(ExecutionMode mode, Duration timeout, Duration autoFillDelay, long sweepMs,
                                  Duration exitReminder) {

    /** The reminder interval when none is configured. */
    static final Duration DEFAULT_EXIT_REMINDER = Duration.ofMinutes(10);

    /** Without a reminder interval: {@link #DEFAULT_EXIT_REMINDER}. */
    public ExecutionProperties(ExecutionMode mode, Duration timeout, Duration autoFillDelay, long sweepMs) {
        this(mode, timeout, autoFillDelay, sweepMs, null);
    }

    @ConstructorBinding
    public ExecutionProperties {
        exitReminder = exitReminder == null ? DEFAULT_EXIT_REMINDER : exitReminder;
        if (exitReminder.isZero() || exitReminder.isNegative()) {
            throw new IllegalArgumentException("signalbot.execution.exit-reminder must be > 0, was " + exitReminder);
        }
        if (mode == null) {
            throw new IllegalArgumentException("signalbot.execution.mode must be set (MANUAL or AUTO), was null");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("signalbot.execution.timeout must be > 0, was " + timeout);
        }
        if (autoFillDelay == null || autoFillDelay.isNegative()) {
            throw new IllegalArgumentException("signalbot.execution.auto-fill-delay must be >= 0, was "
                    + autoFillDelay);
        }
        if (sweepMs <= 0) {
            throw new IllegalArgumentException("signalbot.execution.sweep-ms must be > 0, was " + sweepMs);
        }
        if (mode == ExecutionMode.AUTO && autoFillDelay.compareTo(timeout) > 0) {
            throw new IllegalArgumentException("signalbot.execution.auto-fill-delay (" + autoFillDelay
                    + ") must not exceed signalbot.execution.timeout (" + timeout
                    + ") in AUTO mode: every execution would expire before it could fill");
        }
    }
}
