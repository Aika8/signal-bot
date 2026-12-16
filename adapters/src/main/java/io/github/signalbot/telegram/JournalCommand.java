package io.github.signalbot.telegram;

import io.github.signalbot.application.review.JournalEntry;
import io.github.signalbot.application.review.JournalFormatter;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.JournalStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The text of the Telegram {@code /journal} reply (SB-603): the last {@link #LAST} trades of the {@link JournalStore},
 * newest first, formatted by {@link JournalFormatter}. A failure of the store is a warning line, as for
 * {@code /portfolio}, never an exception.
 */
public class JournalCommand {

    private static final Logger LOG = LoggerFactory.getLogger(JournalCommand.class);

    /** How many trades the reply shows. */
    static final int LAST = 10;

    static final String COMMAND = "/journal";

    private final JournalStore store;

    public JournalCommand(JournalStore store) {
        this.store = store;
    }

    /** The message text; never throws. */
    public String reply() {
        try {
            List<JournalEntry> all = store.entries();
            List<JournalEntry> last = new ArrayList<>(all.subList(Math.max(0, all.size() - LAST), all.size()));
            Collections.reverse(last);
            return JournalFormatter.format(last);
        } catch (SourceFailureException e) {
            LOG.error("{} failed: {}", COMMAND, e.getMessage(), e);
            return "⚠️ " + COMMAND + " unavailable: " + e.getMessage();
        } catch (RuntimeException e) {
            // As AUTO-20261207-3: only the class name, the message may carry SQL or a URL.
            LOG.error("{} failed with an internal error", COMMAND, e);
            return "⚠️ " + COMMAND + " unavailable: internal error (" + e.getClass().getSimpleName()
                    + "); see the log";
        }
    }
}
