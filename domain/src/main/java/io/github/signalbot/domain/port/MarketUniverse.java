package io.github.signalbot.domain.port;

import java.time.LocalDate;
import java.util.SortedSet;

/** Answers which symbols could be traded on a given day (D-010 §5). */
public interface MarketUniverse {

    /**
     * Returns the symbols that could be traded on {@code day}, sorted alphabetically.
     *
     * <p>An empty set means only "the source answered: no symbols on that day". A failed or malformed source
     * throws {@link SourceFailureException} (D-001); it never returns an empty or partial set in its place.
     *
     * @throws SourceFailureException if the source failed or answered malformed data
     */
    SortedSet<String> symbolsOn(LocalDate day);
}
