package io.github.signalbot.domain.port;

import io.github.signalbot.domain.model.Verdict;

/** Sends a verdict with a short context summary to a human channel. */
public interface Notifier {

    void send(Verdict verdict, String contextSummary);

    /** Reports that no verdict could be built for a symbol (source or engine failure). */
    void alert(String symbol, String message);

    /**
     * An alert whose sender must know whether it went out, to try again later. A channel that can tell overrides
     * this.
     *
     * @return whether the message was handed over to the channel
     */
    default boolean deliver(String subject, String message) {
        alert(subject, message);
        return true;
    }
}
