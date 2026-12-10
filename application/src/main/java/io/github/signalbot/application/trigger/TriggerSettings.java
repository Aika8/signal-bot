package io.github.signalbot.application.trigger;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;

/**
 * Thresholds for the trigger rules.
 *
 * <p>Impossible values are refused here: a threshold of zero or less would make every tick a T1 trigger
 * (a paid Claude call per symbol per debounce period); a window of zero or less would reset the reference
 * price on every tick, so T1 would never fire. Nothing is tuned, only impossible values are refused.
 *
 * @param priceMovePct minimum absolute move from the reference price (0.03 == 3%); must be positive
 * @param priceWindow  the window within which the move must occur; must be positive
 */
public record TriggerSettings(BigDecimal priceMovePct, Duration priceWindow) {

    public TriggerSettings {
        Objects.requireNonNull(priceMovePct, "priceMovePct must not be null");
        Objects.requireNonNull(priceWindow, "priceWindow must not be null");
        if (priceMovePct.signum() <= 0) {
            throw new IllegalArgumentException(
                    "priceMovePct must be positive, was " + priceMovePct.toPlainString());
        }
        if (priceWindow.isZero() || priceWindow.isNegative()) {
            throw new IllegalArgumentException("priceWindow must be positive, was " + priceWindow);
        }
    }
}
