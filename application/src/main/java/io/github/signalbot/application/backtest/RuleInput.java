package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars.BarView;

import java.util.Objects;

/**
 * What an {@link EntryRule} sees of one symbol on one day (D-010 §4): the split-adjusted bars for ATR, returns,
 * averages and stops, the raw bars for price levels and share volumes. Both come from
 * {@link io.github.signalbot.application.lab.PointInTimeBars#view(java.time.LocalDate)} as of the same day.
 *
 * @param adjusted the split-adjusted bars up to the day
 * @param raw      the raw (unadjusted) bars up to the same day
 */
public record RuleInput(BarView adjusted, BarView raw) {

    /**
     * @throws NullPointerException     if a view is null
     * @throws IllegalArgumentException if the two views are not as of the same day
     */
    public RuleInput {
        Objects.requireNonNull(adjusted, "adjusted");
        Objects.requireNonNull(raw, "raw");
        if (!adjusted.asOf().equals(raw.asOf())) {
            throw new IllegalArgumentException(
                    "adjusted view as of " + adjusted.asOf() + " but raw view as of " + raw.asOf());
        }
    }
}
