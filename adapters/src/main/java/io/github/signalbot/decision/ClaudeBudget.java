package io.github.signalbot.decision;

import io.github.signalbot.config.ClaudeBudgetProperties;
import io.github.signalbot.config.ClaudeBudgetProperties.Price;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.ClaudeCallStore;
import io.github.signalbot.persistence.ClaudeCallStore.Call;
import io.github.signalbot.persistence.ClaudeCallStore.Limit;
import io.github.signalbot.persistence.ClaudeCallStore.Spent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * The hard cap on Claude spend (D-014). {@link #reserve} runs before every attempt: under a lock on the budget's row
 * it adds the worst case of the call to everything the budget has spent or reserved, and refuses the call when the
 * sum would pass the limit. So the spend cannot pass the cap, however many callers run at once and whatever crashes:
 * a reservation counts until its answer is settled or the API said it was not billed.
 *
 * <p>Verdicts on held symbols may use the whole daily cap, everything else in {@link ClaudeBucket#SIGNALS} the cap
 * minus the held reserve. A limit once reached stays closed until the next key; the operator is told once
 * ({@link ClaudeBudgetAlerts}). Stops and trailing exits never come here.
 */
@Component
public class ClaudeBudget {

    /** A US session is one budget day. */
    static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    /** Tokens the API may add around the two prompts (roles, separators, its own instructions). */
    static final long INPUT_OVERHEAD_TOKENS = 1_000;
    /** The SDK gives up on an answer after 10 minutes; an older reservation will not be settled any more. */
    static final Duration IN_FLIGHT = Duration.ofMinutes(10);

    private static final Logger LOG = LoggerFactory.getLogger(ClaudeBudget.class);

    private final ClaudeCallStore store;
    private final ClaudeBudgetProperties budget;
    private final ClaudeProperties claude;
    private final ClaudeBudgetAlerts alerts;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /** @throws IllegalStateException when Claude is enabled with a model that has no configured price */
    public ClaudeBudget(ClaudeCallStore store, ClaudeBudgetProperties budget, ClaudeProperties claude,
                        ClaudeBudgetAlerts alerts, PlatformTransactionManager transactionManager, Clock clock) {
        if (claude.enabled() && budget.prices().get(claude.model()) == null) {
            throw new IllegalStateException("signalbot.claude.enabled=true but signalbot.claude.budget.prices has no "
                    + "price for the model '" + claude.model() + "', so its spend cannot be capped. Add the price or "
                    + "set signalbot.claude.enabled to false.");
        }
        this.store = store;
        this.budget = budget;
        this.claude = claude;
        this.alerts = alerts;
        // Its own transaction, whatever the caller runs in: the reservation must be visible before the HTTP call.
        // READ_COMMITTED: the sum read after the lock sees what the previous holder of the lock committed.
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    /** Either the {@code id} of the reservation, or ({@code id == null}) the limit in USD that refused it. */
    private record Outcome(Long id, Spent spent, Limit limit, BigDecimal limitUsd, boolean closed) {
    }

    /**
     * Reserves the worst case of one attempt.
     *
     * @return the id to {@link #settle}, {@link #release} or {@link #unknown} afterwards
     * @throws ClaudeBudgetExceededException when it does not fit: make no call
     * @throws SourceFailureException        when the budget cannot be read: make no call either (D-001)
     */
    public long reserve(ClaudeRequest rawRequest) {
        ClaudeRequest request = rawRequest.withDefaultMaxTokens(claude.maxTokens());
        Instant now = clock.instant();
        String bucket = request.bucket().name();
        String key = key(request);
        BigDecimal worst = price().worstCase(maxInputTokens(request), request.maxTokens());
        Limit limit = limit(request);
        BigDecimal limitUsd = limitUsd(request);
        BigDecimal capUsd = capUsd(request);

        Outcome outcome;
        try {
            outcome = transaction.execute(tx -> {
                store.lock(bucket, key);
                Spent spent = store.spent(bucket, key, now.minus(IN_FLIGHT));
                if (store.isReached(bucket, key, Limit.CAP, capUsd)) {
                    return new Outcome(null, spent, Limit.CAP, capUsd, true);
                }
                if (store.isReached(bucket, key, limit, limitUsd)) {
                    return new Outcome(null, spent, limit, limitUsd, true);
                }
                if (spent.total().add(worst).compareTo(limitUsd) <= 0) {
                    return new Outcome(store.insertReserved(call(request, key), worst, now), spent, limit,
                            limitUsd, false);
                }
                // Calls in flight usually cost far less than they reserve, so they alone do not close the budget.
                boolean closed = spent.total().subtract(spent.inFlight()).add(worst).compareTo(limitUsd) > 0;
                if (closed) {
                    store.markReached(bucket, key, limit, limitUsd);
                }
                return new Outcome(null, spent, limit, limitUsd, closed);
            });
        } catch (RuntimeException e) {
            throw new SourceFailureException("claude-budget", "the spend could not be read or reserved ("
                    + e.getClass().getSimpleName() + "), so Claude was not called", e);
        }
        if (outcome.id() != null) {
            return outcome.id();
        }
        if (outcome.closed()) {
            alerts.reached(request.bucket(), key, outcome.limit(), outcome.limitUsd(), capUsd,
                    outcome.spent().total(), worst);
        }
        throw new ClaudeBudgetExceededException("Claude budget " + bucket + " " + key + ": "
                + ClaudeBudgetAlerts.usd(outcome.spent().total()) + " spent or reserved of "
                + ClaudeBudgetAlerts.usd(outcome.limitUsd()) + ", this call could cost up to "
                + ClaudeBudgetAlerts.usd(worst)
                + (outcome.closed() ? "" : " (calls still in flight hold the rest)"), outcome.closed());
    }

    /**
     * Replaces the reservation by the real cost. A failure here is only logged: the answer is already paid for and
     * the reservation keeps counting.
     */
    public void settle(long id, TokenUsage usage) {
        BigDecimal actual = price().cost(usage.input(), usage.output(), usage.cacheWrite(), usage.cacheRead());
        finish(id, "settled", () -> store.settle(id, actual, usage.input(), usage.output(), usage.cacheWrite(),
                usage.cacheRead(), clock.instant()));
    }

    /** The API did not bill the attempt. */
    public void release(long id) {
        finish(id, "released", () -> store.release(id, clock.instant()));
    }

    /** The attempt may have been billed: the reservation stays. */
    public void unknown(long id) {
        finish(id, "marked unknown", () -> store.markUnknown(id, clock.instant()));
    }

    /**
     * Records the call a dry run did not make: a realistic estimate of its cost, and whether the cap would have
     * refused it after the real spend and the dry-run calls of the same day. Calls nobody.
     *
     * @param prompt the request that would have been sent, or {@code null} when it could not be built
     */
    public void recordDryRun(String symbol, ClaudeRequest prompt) {
        ClaudeRequest request = (prompt != null ? prompt
                : new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, symbol, false, "", "", null))
                .withDefaultMaxTokens(claude.maxTokens());
        Instant now = clock.instant();
        String key = key(request);
        String bucket = request.bucket().name();
        Price price = budget.prices().get(claude.model());
        Long input = prompt == null ? null : estimatedInputTokens(request);
        Long output = prompt == null ? null : budget.dryRunOutputTokens();
        BigDecimal estimated = prompt == null || price == null ? null : price.cost(input, output, 0, 0);
        BigDecimal worst = price == null ? BigDecimal.ZERO
                : price.worstCase(maxInputTokens(request), request.maxTokens());
        transaction.executeWithoutResult(tx -> {
            store.lock(bucket, key);
            BigDecimal spent = store.spent(bucket, key, now).total().add(store.dryRunSpent(bucket, key));
            boolean wouldStop = spent.add(worst).compareTo(limitUsd(request)) > 0;
            store.insertDryRun(call(request, key), input, output, estimated, wouldStop, now);
        });
    }

    private void finish(long id, String what, Runnable update) {
        try {
            update.run();
        } catch (RuntimeException e) {
            LOG.error("Claude call {} could not be {}; its full reservation keeps counting", id, what, e);
        }
    }

    private String key(ClaudeRequest request) {
        return request.bucket() == ClaudeBucket.SCAN ? request.budgetKey()
                : LocalDate.now(clock.withZone(NEW_YORK)).toString();
    }

    private Call call(ClaudeRequest request, String key) {
        return new Call(request.bucket().name(), key, request.purpose().name(), request.symbol(), claude.model());
    }

    private Price price() {
        Price price = budget.prices().get(claude.model());
        if (price == null) {
            throw new IllegalStateException("no price configured for the model '" + claude.model() + "'");
        }
        return price;
    }

    private Limit limit(ClaudeRequest request) {
        boolean shared = request.bucket() == ClaudeBucket.SIGNALS && !request.held()
                && budget.heldReserveUsd().signum() > 0;
        return shared ? Limit.SHARED : Limit.CAP;
    }

    private BigDecimal limitUsd(ClaudeRequest request) {
        return limit(request) == Limit.SHARED ? capUsd(request).subtract(budget.heldReserveUsd()) : capUsd(request);
    }

    private BigDecimal capUsd(ClaudeRequest request) {
        return request.bucket() == ClaudeBucket.SCAN ? budget.scanUsd() : budget.signalsPerDayUsd();
    }

    /** An upper bound: a token is never shorter than one UTF-8 byte. */
    private static long maxInputTokens(ClaudeRequest request) {
        return INPUT_OVERHEAD_TOKENS + utf8Length(request.system()) + utf8Length(request.user());
    }

    private long estimatedInputTokens(ClaudeRequest request) {
        BigDecimal chars = BigDecimal.valueOf((long) request.system().length() + request.user().length());
        return chars.divide(budget.dryRunCharsPerToken(), 0, RoundingMode.CEILING).longValueExact();
    }

    private static long utf8Length(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
