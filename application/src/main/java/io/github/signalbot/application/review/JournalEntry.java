package io.github.signalbot.application.review;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One trade of the journal: why it was entered, its exit plan (the stop and where the stop came from) and, once
 * closed, how it ended and its result in R ({@link RMultiple}).
 *
 * <p>An open trade has {@code exited}, {@code exitPrice}, {@code exitKind} and {@code resultR} all null. A closed
 * trade has {@code exited} and {@code exitPrice}; {@code exitKind} (e.g. {@code stop}, {@code trail},
 * {@code verdict}) and {@code resultR} may still be null when they were not stored.
 *
 * @param entered    the date of the opening fill, not null
 * @param symbol     the ticker, not blank
 * @param entryPrice the entry price, not null
 * @param stop       the stop armed at entry, or null when not recorded
 * @param stopSource where the stop came from (e.g. {@code claude}, {@code atr}), or null when not recorded; a
 *                   plain string so the journal does not depend on how the stop policy names its sources
 * @param reason     the rationale of the decision that opened the trade, or null when not recorded
 * @param exited     the date of the closing fill, or null for an open trade
 * @param exitPrice  the exit price, null exactly when {@code exited} is null
 * @param exitKind   how the trade was closed, or null (always null for an open trade)
 * @param resultR    the result in R, or null when no 1R was stored (always null for an open trade)
 */
public record JournalEntry(LocalDate entered, String symbol, BigDecimal entryPrice, BigDecimal stop,
                           String stopSource, String reason, LocalDate exited, BigDecimal exitPrice,
                           String exitKind, BigDecimal resultR) {

    public JournalEntry {
        if (entered == null) {
            throw new IllegalArgumentException("entered is required");
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        if (entryPrice == null) {
            throw new IllegalArgumentException("entryPrice is required");
        }
        if (exited == null && (exitPrice != null || exitKind != null || resultR != null)) {
            throw new IllegalArgumentException("an open trade has no exit price, exit kind or result");
        }
        if (exited != null && exitPrice == null) {
            throw new IllegalArgumentException("a closed trade needs its exit price");
        }
    }

    /** @return true when the trade has no closing fill yet */
    public boolean isOpen() {
        return exited == null;
    }
}
