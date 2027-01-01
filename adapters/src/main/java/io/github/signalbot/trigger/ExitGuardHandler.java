package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.application.trigger.TrailingSnapshot;
import io.github.signalbot.application.trigger.TrailingState;
import io.github.signalbot.config.SchedulingConfig;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.persistence.FiredExitStore;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Acts on a protective exit: pushes an immediate Telegram alert and submits a
 * SELL execution. Bypasses Claude, debounce, the 24h holding rule and the daily
 * loss block entirely. The SELL still goes through the PENDING confirmation flow. A trailing exit (D-004)
 * carries its suggested limit (breakout − spread) into the execution.
 */
@Component
public class ExitGuardHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ExitGuardHandler.class);

    private final PortfolioReader portfolioReader;
    private final ObjectProvider<Notifier> notifier;
    private final ExitGuard exitGuard;
    private final PositionGuardStore guardStore;
    private final ExecutionService executionService;
    /**
     * AUTO-20261128-1: symbols whose fired guard could not be deleted from storage, with the levels of that fired
     * guard, so a retry deletes only that guard's row and never a newer one. In memory only (see the tech-debt note).
     */
    private final Map<String, FiredGuard> failedDeletes = new ConcurrentHashMap<>();

    /** How often the operator is told again that a fired exit still has no SELL. */
    static final Duration UNSUBMITTED_ALERT = Duration.ofMinutes(10);
    /** Symbol -> a fired exit whose SELL is not submitted yet (D-013). */
    private final Map<String, Unsubmitted> unsubmitted = new ConcurrentHashMap<>();
    private final Clock clock;
    private final FiredExitStore firedExits;
    /** Symbol -> a fired exit that is not done yet, from the moment it fires until its SELL is submitted. */
    private final Map<String, ExitSignal> open = new ConcurrentHashMap<>();
    /** Symbols whose exit is done but whose stored row could not be removed; it would block a later BUY. */
    private final Set<String> toForget = ConcurrentHashMap.newKeySet();
    /** Held while a row of {@code fired_exits} is written or removed, so a late removal never hits a new exit. */
    private final Object rows = new Object();

    private record Unsubmitted(ExitSignal signal, Instant alertedAt) {
    }

    /**
     * The levels a fired guard is recognised by in storage: its trailing levels (D-004) when it had them, else its
     * stop when the stop is what fired ({@code null} when unknown, e.g. a fixed take-profit fired).
     */
    private record FiredGuard(TrailingLevels trailing, BigDecimal stop) {

        /** The scale of the {@code position_guards} level columns. */
        private static final int STORED_SCALE = 6;

        boolean matches(StoredGuard row) {
            if (trailing != null) {
                return row.trailing() != null
                        && same(trailing.activation(), row.trailing().activation())
                        && same(trailing.offset(), row.trailing().offset())
                        && same(trailing.spread(), row.trailing().spread());
            }
            if (row.trailing() == null) {
                return stop == null || same(stop, row.stop());
            }
            // AUTO-20261218-20: GuardLoader arms a row with an inconsistent trailing state as stop-only, so its fired
            // guard has no trailing levels while the row still has them. Recognise it by its stop, but only when the
            // row's trailing state is that inconsistent one: a new fill's trailing row (consistent state) stays.
            return stop != null && same(stop, row.stop()) && inconsistentTrailingState(row);
        }

        /** The same check {@code GuardLoader} falls back to stop-only on (the {@link TrailingState} invariants). */
        private static boolean inconsistentTrailingState(StoredGuard row) {
            try {
                new TrailingState(row.best(), row.activated());
                return false;
            } catch (IllegalArgumentException e) {
                return true;
            }
        }

        /**
         * Compares at the stored columns' scale ({@code NUMERIC(20, 6)}, V3 and V7): the in-memory levels are
         * unrounded (e.g. a spread of {@code 0.1 × ATR} has 7 decimals) and Postgres rounds them half-up when it
         * stores them, so an exact comparison would never recognise the fired guard's own row. Same reason as the
         * {@code CAST(... AS NUMERIC(20, 6))} in {@code PositionGuardStore.saveTrailingState}.
         */
        private static boolean same(BigDecimal a, BigDecimal b) {
            return a != null && b != null && stored(a).compareTo(stored(b)) == 0;
        }

        private static BigDecimal stored(BigDecimal v) {
            return v.setScale(STORED_SCALE, RoundingMode.HALF_UP);
        }
    }

    public ExitGuardHandler(PortfolioReader portfolioReader, ObjectProvider<Notifier> notifier,
                            ExitGuard exitGuard, PositionGuardStore guardStore, ExecutionService executionService) {
        this(portfolioReader, notifier, exitGuard, guardStore, executionService, Clock.systemUTC());
    }

    public ExitGuardHandler(PortfolioReader portfolioReader, ObjectProvider<Notifier> notifier,
                            ExitGuard exitGuard, PositionGuardStore guardStore, ExecutionService executionService,
                            Clock clock) {
        this(portfolioReader, notifier, exitGuard, guardStore, executionService, clock, null);
    }

    /** @param firedExits where a fired exit is kept until its SELL is submitted; {@code null} = in memory only */
    @Autowired
    public ExitGuardHandler(PortfolioReader portfolioReader, ObjectProvider<Notifier> notifier,
                            ExitGuard exitGuard, PositionGuardStore guardStore, ExecutionService executionService,
                            Clock clock, FiredExitStore firedExits) {
        this.firedExits = firedExits;
        this.portfolioReader = portfolioReader;
        this.notifier = notifier;
        this.exitGuard = exitGuard;
        this.guardStore = guardStore;
        this.executionService = executionService;
        this.clock = clock;
    }

    public void handle(ExitSignal signal) {
        String symbol = signal.symbol();
        FiredGuard firedGuard = firedGuard(signal);
        // Disarm so the level never re-fires until a new verdict re-arms it.
        exitGuard.disarm(symbol);
        open.put(symbol, signal);
        try {
            // D-013: first the exit, then its guard. When the exit cannot be written the stored guard stays, and a
            // restart arms it again; the delete is then retried together with the write.
            save(signal);
            guardStore.delete(symbol);
            failedDeletes.remove(symbol);
        } catch (RuntimeException e) {
            // AUTO-20261127-5: a store outage must not silence a fired exit. The in-memory guard is disarmed;
            // the alert and the SELL still go out now. AUTO-20261128-1: the delete is remembered and retried on
            // every guard tick, so the stored row is gone soon after the store recovers and does not re-arm the
            // fired guard on a later restart.
            failedDeletes.put(symbol, firedGuard);
            LOG.error("Exit {} for {}: storing the exit or deleting its guard failed; alerting anyway",
                    signal.type(), symbol, e);
        }

        Position held;
        try {
            held = findPosition(symbol);
        } catch (RuntimeException e) {
            // D-001: a failed source throws. The guard is already gone, so the alert is the only trace left:
            // send it without a quantity and submit no SELL (nothing to size it with).
            LOG.error("Exit {} for {}: portfolio read failed; alerting without a position check",
                    signal.type(), symbol, e);
            push(symbol, signal, " (position not checked)", false);
            alertNoPrompt(symbol, "the portfolio could not be read", e);
            unsubmitted.put(symbol, new Unsubmitted(signal, Instant.now(clock)));
            return;
        }
        if (held == null) {
            LOG.info("Exit {} for {} but no position held; disarmed only", signal.type(), symbol);
            done(signal);
            return;
        }
        push(symbol, signal, "", true);
        try {
            submitSell(signal, held);
        } catch (RuntimeException e) {
            // AUTO-20261212-12: the "SELL now" alert is already out; tell the operator no prompt follows.
            alertNoPrompt(symbol, "the SELL could not be created", e);
            unsubmitted.put(symbol, new Unsubmitted(signal, Instant.now(clock)));
            throw e;
        }
        done(signal);
    }

    /** D-013: the exits a restart interrupted; the next guard tick submits them. */
    void restore(List<ExitSignal> signals) {
        for (ExitSignal signal : signals) {
            LOG.warn("Exit {} for {} fired before the restart and has no SELL yet; submitting it now", signal.type(),
                    signal.symbol());
            open.putIfAbsent(signal.symbol(), signal);
            unsubmitted.putIfAbsent(signal.symbol(), new Unsubmitted(signal, Instant.EPOCH));
        }
    }

    private void save(ExitSignal signal) {
        if (firedExits != null) {
            synchronized (rows) {
                firedExits.save(signal, Instant.now(clock));
            }
        }
    }

    /** Only this exit: a newer one of the symbol may have fired meanwhile, and keeps its row. */
    private void done(ExitSignal signal) {
        open.remove(signal.symbol(), signal);
        forget(signal.symbol());
    }

    /**
     * Removes the stored row of an exit that is done; retried on the guard tick when it fails. While the fired guard
     * is still stored the row stays too, so that a restart deletes that guard instead of arming it again.
     */
    private void forget(String symbol) {
        if (firedExits == null) {
            return;
        }
        synchronized (rows) {
            if (open.containsKey(symbol) || failedDeletes.containsKey(symbol)) {
                return;
            }
            try {
                firedExits.delete(symbol);
                toForget.remove(symbol);
            } catch (RuntimeException e) {
                toForget.add(symbol);
                LOG.warn("The fired exit of {} is done, but its stored row could not be removed; retrying: {}", symbol,
                        e.toString());
            }
        }
    }

    private void submitSell(ExitSignal signal, Position held) {
        Verdict sell = new Verdict(signal.symbol(), Action.SELL, held.quantity(), signal.triggerPrice(),
                null, null, 1.0, signal.type() + " hit at " + signal.triggerPrice(),
                Instant.now().plus(Duration.ofMinutes(15)));
        if (signal.suggestedLimit() == null) {
            executionService.submit(sell, ExecutionSource.EXIT, signal.triggerPrice());
        } else {
            // EXIT_TRAIL (D-004): ref = breakout price, suggested limit = breakout − spread, stored with the row.
            executionService.submit(sell, ExecutionSource.EXIT, signal.triggerPrice(), null,
                    signal.suggestedLimit());
        }
    }

    /**
     * D-013: retries, on the guard tick, the SELL of a fired exit that could not be submitted (the portfolio or the
     * database failed at that moment). Its guard is gone, so without this the exit would be lost after one alert.
     * Dropped when the shares are no longer held, an exit of the symbol is already PENDING, or a newer guard is armed;
     * the last is told to the operator, because that guard may have a lower stop.
     * While it keeps failing the operator is alerted again every {@link #UNSUBMITTED_ALERT}. Kept in {@code fired_exits}
     * too, so a restart goes on with it ({@link #restore}).
     */
    synchronized void retryUnsubmitted() {
        for (Map.Entry<String, Unsubmitted> entry : Map.copyOf(unsubmitted).entrySet()) {
            String symbol = entry.getKey();
            Unsubmitted exit = entry.getValue();
            try {
                Position held = findPosition(symbol);
                boolean pending = executionService.pending().stream()
                        .anyMatch(r -> r.source() == ExecutionSource.EXIT && symbol.equals(r.symbol()));
                boolean replaced = held != null && !pending && exitGuard.armedSymbols().contains(symbol);
                if (replaced) {
                    LOG.warn("Exit {} for {}: dropped, a newer guard is armed", exit.signal().type(), symbol);
                    alert(symbol, exit.signal().type() + " hit at " + plain(exit.signal().triggerPrice())
                            + " got no SELL and is dropped: a newer stop guard is armed for " + symbol
                            + ". Sell by hand if you want out.");
                } else if (held != null && !pending) {
                    submitSell(exit.signal(), held);
                    LOG.info("Exit {} for {}: the SELL is submitted on retry", exit.signal().type(), symbol);
                }
                unsubmitted.remove(symbol, exit);
                done(exit.signal());
            } catch (RuntimeException e) {
                LOG.error("Exit {} for {}: the SELL could still not be submitted", exit.signal().type(), symbol, e);
                Instant now = Instant.now(clock);
                if (!now.isBefore(exit.alertedAt().plus(UNSUBMITTED_ALERT))
                        && unsubmitted.replace(symbol, exit, new Unsubmitted(exit.signal(), now))) {
                    alertNoPrompt(symbol, "the SELL still could not be created, retrying", e);
                }
            }
        }
    }

    /** AUTO-20261128-1: the levels of the guard that just fired, read before it is disarmed. */
    private FiredGuard firedGuard(ExitSignal signal) {
        TrailingLevels trailing = exitGuard.snapshot(signal.symbol()).map(TrailingSnapshot::levels).orElse(null);
        BigDecimal stop = signal.type() == ExitType.EXIT_STOP ? signal.level() : null;
        return new FiredGuard(trailing, stop);
    }

    /**
     * AUTO-20261128-1: retries, on the guard tick (same delay as the snapshot poll), the stored-guard deletes that
     * failed when their exit fired. A row is deleted only when it is still the fired guard's (same levels): a
     * symbol armed again in memory, a row that is already gone, or a row a new fill wrote with other levels (also
     * in the moment between a fill's store write and its in-memory arm) is forgotten, not deleted.
     */
    @Scheduled(fixedDelayString = "${signalbot.trigger.guard-snapshot-ms:30000}", scheduler = SchedulingConfig.EXITS)
    public void onTick() {
        retryFailedDeletes();
        retryUnsubmitted();
        Set.copyOf(toForget).forEach(this::forget);
    }

    /**
     * AUTO-20261128-1: one retry round, as run by {@link #onTick()}.
     *
     * @return the symbols whose fired guard is still stored because the retry failed again
     */
    public synchronized Set<String> retryFailedDeletes() {
        if (failedDeletes.isEmpty()) {
            return Set.of();
        }
        Map<String, StoredGuard> stored;
        try {
            stored = new HashMap<>();
            for (StoredGuard row : guardStore.findAllGuards()) {
                stored.put(row.secCode(), row);
            }
        } catch (RuntimeException e) {
            LOG.error("Fired guards {}: reading the stored guards failed; retrying on the next tick",
                    failedDeletes.keySet(), e);
            return Set.copyOf(failedDeletes.keySet());
        }
        Set<String> armed = exitGuard.armedSymbols();
        for (Map.Entry<String, FiredGuard> entry : Map.copyOf(failedDeletes).entrySet()) {
            String symbol = entry.getKey();
            StoredGuard row = stored.get(symbol);
            if (armed.contains(symbol) || row == null || !entry.getValue().matches(row)) {
                failedDeletes.remove(symbol, entry.getValue());
                forget(symbol);
                continue;
            }
            try {
                ExitSignal notDone = open.get(symbol);
                if (notDone != null) {
                    save(notDone);
                }
                guardStore.delete(symbol);
                failedDeletes.remove(symbol, entry.getValue());
                forget(symbol);
                LOG.info("Fired guard for {}: the stored row is deleted on retry", symbol);
            } catch (RuntimeException e) {
                LOG.error("Fired guard for {}: deleting the stored row failed again", symbol, e);
            }
        }
        return Set.copyOf(failedDeletes.keySet());
    }

    /**
     * AUTO-20261212-12: a separate alert (the pinned {@code send} text stays) saying no SELL prompt follows and
     * that the guard, already deleted, will not fire again.
     */
    private void alertNoPrompt(String symbol, String what, RuntimeException cause) {
        String reason = cause.getMessage() != null && !cause.getMessage().isBlank()
                ? cause.getMessage() : cause.getClass().getSimpleName();
        String message = "no SELL prompt follows: " + what + " (" + reason + "). The stop guard for " + symbol
                + " is removed and will not fire again; sell by hand if you hold it.";
        alert(symbol, message);
    }

    private void alert(String symbol, String message) {
        Notifier n = notifier.getIfAvailable();
        if (n != null) {
            try {
                n.alert(symbol, message);
            } catch (RuntimeException alertFailure) {
                LOG.error("Exit for {}: the alert failed: {}", symbol, message, alertFailure);
            }
        } else {
            LOG.info("{}: {}", symbol, message);
        }
    }

    private Position findPosition(String symbol) {
        Portfolio portfolio = portfolioReader.read();
        return portfolio.positions().stream()
                .filter(p -> symbol.equals(p.secCode()))
                .findFirst()
                .orElse(null);
    }

    private void push(String symbol, ExitSignal signal, String note, boolean positionChecked) {
        String message = "SELL " + symbol + " now — " + signal.type() + " hit at " + signal.triggerPrice()
                + (signal.suggestedLimit() == null ? "" : ", limit " + signal.suggestedLimit()) + note;
        Notifier n = notifier.getIfAvailable();
        if (n != null) {
            // AUTO-20261205-2: the rationale explains the rule and the breached level in words; the summary
            // (message) stays as it was, so the notifier prints both.
            Verdict alert = new Verdict(symbol, Action.SELL, java.math.BigDecimal.ZERO, signal.triggerPrice(),
                    null, null, 1.0, explain(signal, positionChecked), Instant.now().plus(Duration.ofMinutes(15)));
            n.send(alert, message);
        } else {
            LOG.info(message);
        }
    }

    /**
     * AUTO-20261205-2: which rule fired and which level was breached, in words, and that this is a rule of the bot
     * rather than a Claude verdict (the alert's confidence 1.0 is not Claude's).
     */
    private static String explain(ExitSignal signal, boolean positionChecked) {
        String price = plain(signal.triggerPrice());
        String level = plain(signal.level());
        String what = switch (signal.type()) {
            case EXIT_STOP -> "Stop-loss: the price " + price + " is at or below the stop " + level + ".";
            case EXIT_TRAIL -> "Trailing take-profit: the price " + price + " fell to or below the trailing level "
                    + level + " after activation.";
            case EXIT_TP -> "Take-profit: the price " + price + " is at or above " + level + ".";
        };
        return what + " A rule of the bot, not a Claude verdict; "
                + (positionChecked ? "a SELL prompt follows." : "position not checked, no SELL prompt.");
    }

    private static String plain(BigDecimal v) {
        return v == null ? "?" : v.stripTrailingZeros().toPlainString();
    }
}
