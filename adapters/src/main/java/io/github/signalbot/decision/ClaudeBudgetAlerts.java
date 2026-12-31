package io.github.signalbot.decision;

import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.persistence.ClaudeCallStore;
import io.github.signalbot.persistence.ClaudeCallStore.Limit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Tells the operator, once per budget and limit, that Claude calls stopped (D-014). "Told" is stored only after the
 * message went out, so it survives a restart and a failed push is tried again on the next refusal.
 */
@Component
public class ClaudeBudgetAlerts {

    static final String SUBJECT = "Claude budget";

    private static final Logger LOG = LoggerFactory.getLogger(ClaudeBudgetAlerts.class);

    private final ClaudeCallStore store;
    private final ObjectProvider<Notifier> notifier;
    /** Two refusals at once send one message: the second one does not wait for the push, it skips it. */
    private final ReentrantLock telling = new ReentrantLock();

    public ClaudeBudgetAlerts(ClaudeCallStore store, ObjectProvider<Notifier> notifier) {
        this.store = store;
        this.notifier = notifier;
    }

    /** Never throws: the refusal itself must reach the caller, told or not. */
    void reached(ClaudeBucket bucket, String key, Limit limit, BigDecimal limitUsd, BigDecimal capUsd,
                 BigDecimal spentUsd, BigDecimal worstUsd) {
        if (!telling.tryLock()) {
            return;
        }
        try {
            if (store.isTold(bucket.name(), key, limit, limitUsd)) {
                return;
            }
            String message = message(bucket, key, limit, limitUsd, capUsd, spentUsd, worstUsd);
            Notifier n = notifier.getIfAvailable();
            if (n == null) {
                LOG.info("{}: {}", SUBJECT, message);
            } else if (n.deliver(SUBJECT, message)) {
                store.markTold(bucket.name(), key, limit, limitUsd);
            }
        } catch (RuntimeException e) {
            LOG.error("The Claude budget alert for {} {} was not sent; retrying on the next refusal", bucket, key, e);
        } finally {
            telling.unlock();
        }
    }

    private static String message(ClaudeBucket bucket, String key, Limit limit, BigDecimal limitUsd,
                                  BigDecimal capUsd, BigDecimal spentUsd, BigDecimal worstUsd) {
        String next = "; the next call could cost up to " + usd(worstUsd) + ". ";
        if (bucket == ClaudeBucket.SCAN) {
            return "scan cap reached: " + usd(spentUsd) + " of " + usd(limitUsd) + " spent on scan " + key + next
                    + "This scan makes no more Claude calls. Signals, stops and trailing exits keep working.";
        }
        if (limit == Limit.SHARED) {
            return "the part for symbols you do not hold (" + usd(limitUsd) + " a day) is used up: " + usd(spentUsd)
                    + " of " + usd(capUsd) + " spent on " + key + " (New York)" + next + "Claude calls for them stop "
                    + "until the next New York day; what is left of the " + usd(capUsd) + " is kept for symbols you "
                    + "hold. Stops and trailing exits keep working.";
        }
        return "daily cap reached: " + usd(spentUsd) + " of " + usd(limitUsd) + " spent on " + key + " (New York)"
                + next + "All Claude calls for signals stop until the next New York day. Stops and trailing exits "
                + "keep working.";
    }

    /** Dollars and cents, rounded up: a spend is never shown smaller than it is. */
    static String usd(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.CEILING).toPlainString();
    }
}
