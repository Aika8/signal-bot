package io.github.signalbot.application.scan;

import java.util.List;

/** The model's answer about a shortlist (D-018), not yet checked by {@link PickRules}. */
public record PickAnswer(List<Pick> picks, List<Rejected> rejected) {

    /**
     * @param symbol   the stock to put on the watchlist
     * @param replaces the watched symbol it replaces, or {@code null} when it takes a free place
     * @param reason   one line: why
     * @param risk     one line: the main risk
     */
    public record Pick(String symbol, String replaces, String reason, String risk) {
    }

    /** A shortlisted stock that was not chosen, with a one-line reason. */
    public record Rejected(String symbol, String reason) {
    }

    public PickAnswer {
        picks = List.copyOf(picks);
        rejected = List.copyOf(rejected);
    }
}
