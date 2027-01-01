package io.github.signalbot.fx;

import io.github.signalbot.domain.port.SourceFailureException;

import java.util.Optional;

/** Dated rates behind {@code FxConverter}; present as a bean only when {@code signalbot.fx.source} is not fixed. */
public interface FxRateSource {

    /**
     * The last good rates, however old they are.
     *
     * @throws SourceFailureException when no rate was ever read; never a default (D-001)
     */
    FxSnapshot current();

    /** Why the last good rates are too old to size a new BUY with; empty when they are fresh enough. */
    Optional<String> staleReason();
}
