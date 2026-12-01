package io.github.signalbot.application.backtest;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * One symbol an {@link EntryRule} would enter, with the score it was ranked by (higher is better).
 *
 * @param symbol the symbol, not blank
 * @param score  the ranking score
 * @param reason why the symbol qualified, for the report
 */
public record Candidate(String symbol, BigDecimal score, String reason) {

    /** @throws IllegalArgumentException if a field is null or the symbol is blank */
    public Candidate {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is blank");
        }
        if (score == null) {
            throw new IllegalArgumentException("score is null");
        }
        if (reason == null) {
            throw new IllegalArgumentException("reason is null");
        }
    }
}
