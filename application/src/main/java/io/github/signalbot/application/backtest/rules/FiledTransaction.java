package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.domain.model.InsiderTransaction;

import java.time.LocalDate;

/**
 * An insider transaction with the date its filing became public on EDGAR (D-010 §7: R4 knows a purchase from the
 * filing date, not from the transaction date).
 *
 * @param filed the filing date of the Form 4 (or 4/A) that reported {@code tx}
 * @param tx    the reported transaction
 */
public record FiledTransaction(LocalDate filed, InsiderTransaction tx) {

    /** @throws IllegalArgumentException if a field is null */
    public FiledTransaction {
        if (filed == null) {
            throw new IllegalArgumentException("filed is null");
        }
        if (tx == null) {
            throw new IllegalArgumentException("tx is null");
        }
    }
}
