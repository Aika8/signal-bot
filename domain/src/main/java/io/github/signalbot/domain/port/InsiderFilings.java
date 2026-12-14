package io.github.signalbot.domain.port;

import io.github.signalbot.domain.model.InsiderTransaction;

import java.time.LocalDate;
import java.util.List;

/**
 * Returns insider transactions (SEC Form 4) filed for a ticker within a filing-date window.
 * An empty list means "the source answered: nothing filed"; a failed or malformed
 * response throws {@link SourceFailureException} (D-001).
 */
public interface InsiderFilings {

    /** Transactions on filings whose filing date lies in {@code [from, to]}, both inclusive. */
    List<InsiderTransaction> transactionsFiledBetween(String ticker, LocalDate from, LocalDate to);
}
