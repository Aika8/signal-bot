package io.github.signalbot.domain.model;

import java.time.LocalDate;

/**
 * Where a snapshot's FX rates come from.
 *
 * @param source short name of the publisher, e.g. {@code NBK}
 * @param date   the day the publisher states for the rates
 */
public record FxOrigin(String source, LocalDate date) {
}
