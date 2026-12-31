package io.github.signalbot.decision;

import io.github.signalbot.persistence.ClaudeCallStore;
import io.github.signalbot.persistence.ClaudeCallStore.DryRunTotals;
import io.github.signalbot.persistence.ClaudeCallStore.Totals;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/**
 * What Claude cost between two instants (D-014), for reports. Each attempt counts as one call at the moment it was
 * reserved; an attempt with an unknown outcome counts at its worst case, one the API did not bill does not count.
 */
@Service
public class ClaudeSpend {

    private final ClaudeCallStore store;

    public ClaudeSpend(ClaudeCallStore store) {
        this.store = store;
    }

    /** Paid (or possibly paid) calls of the bucket in {@code [from, to)} and their cost in USD. */
    public Totals between(ClaudeBucket bucket, Instant from, Instant to) {
        return store.totalsBetween(bucket.name(), from, to);
    }

    /** The calls a dry run would have made in {@code [from, to)} and their estimated cost in USD. */
    public DryRunTotals dryRunBetween(ClaudeBucket bucket, Instant from, Instant to) {
        return store.dryRunBetween(bucket.name(), from, to);
    }

    /** One line for a report: calls and cost of all buckets, then the dry-run calls if there were any. */
    public String line(Instant from, Instant to) {
        int calls = 0;
        BigDecimal usd = BigDecimal.ZERO;
        for (ClaudeBucket bucket : ClaudeBucket.values()) {
            Totals totals = between(bucket, from, to);
            calls += totals.calls();
            usd = usd.add(totals.usd());
        }
        String line = "Claude calls: " + calls + ", cost " + cents(usd) + " USD";
        DryRunTotals dry = dryRunBetween(ClaudeBucket.SIGNALS, from, to);
        if (dry.calls() == 0) {
            return line;
        }
        return line + "; dry run: " + dry.calls() + " would-be calls, about " + cents(dry.estimatedUsd()) + " USD"
                + (dry.withoutEstimate() == 0 ? "" : " (" + dry.withoutEstimate() + " without an estimate)")
                + ", " + dry.capWouldStop() + " over the cap";
    }

    private static String cents(BigDecimal usd) {
        return usd.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
