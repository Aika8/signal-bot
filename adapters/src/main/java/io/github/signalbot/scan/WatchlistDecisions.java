package io.github.signalbot.scan;

import io.github.signalbot.application.scan.PickRules;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.persistence.PickStore;
import io.github.signalbot.persistence.PickStore.Proposal;
import io.github.signalbot.persistence.PickStore.State;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.WatchlistStore;
import io.github.signalbot.persistence.WatchlistStore.WatchedSymbol;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The operator's answers to proposed stocks (D-018): the only way onto the watchlist and off it. Every answer is
 * checked against the list and the positions of this moment, not of the moment of the proposal. Each method returns
 * the reply for the operator.
 */
@Component
public class WatchlistDecisions {

    private final PickStore picks;
    private final WatchlistStore watchlist;
    private final PositionStore positions;
    private final WatchlistProperties configured;
    private final Clock clock;

    public WatchlistDecisions(PickStore picks, WatchlistStore watchlist, PositionStore positions,
                              WatchlistProperties configured, Clock clock) {
        this.picks = picks;
        this.watchlist = watchlist;
        this.positions = positions;
        this.configured = configured;
        this.clock = clock;
    }

    /** Puts everything of the first list that still waits on the watchlist. */
    @Transactional
    public String approveList(long runId) {
        List<Proposal> waiting = picks.pending().stream().filter(p -> p.runId() == runId).toList();
        if (waiting.isEmpty()) {
            return "This list was answered already or replaced by a newer one; nothing changed.";
        }
        List<WatchedSymbol> after = new ArrayList<>(watchlist.active());
        for (Proposal p : waiting) {
            Optional<String> refusal = refusal(p, after);
            if (refusal.isPresent()) {
                return refusal.get() + " Nothing changed; decline that stock or send /scan for a new list.";
            }
            after.add(new WatchedSymbol(p.symbol(), p.company(), p.sector(), clock.instant()));
        }
        for (Proposal p : waiting) {
            if (picks.decide(p.id(), State.APPROVED, clock.instant())) {
                watchlist.add(p.symbol(), p.company(), p.sector(), p.runId(), clock.instant());
            }
        }
        return "Approved. " + status();
    }

    /** Approves one weekly change. */
    @Transactional
    public String approveChange(long pickId) {
        Proposal p = picks.find(pickId).orElse(null);
        if (p == null || p.state() != State.PENDING) {
            return answered(p);
        }
        List<WatchedSymbol> after = watchlist.active().stream()
                .filter(w -> !w.symbol().equals(p.replaces())).toList();
        if (p.replaces() != null && held(p.replaces())) {
            return p.replaces() + " is held now, so it stays; " + p.symbol() + " was not added.";
        }
        if (p.replaces() != null && watchlist.active().stream().noneMatch(w -> w.symbol().equals(p.replaces()))) {
            return p.replaces() + " is not on the watchlist any more, so there is nothing to replace; " + p.symbol()
                    + " was not added.";
        }
        Optional<String> refusal = refusal(p, after);
        if (refusal.isPresent()) {
            return refusal.get();
        }
        if (!picks.decide(pickId, State.APPROVED, clock.instant())) {
            return answered(p);
        }
        if (p.replaces() != null) {
            watchlist.remove(p.replaces(), clock.instant());
        }
        watchlist.add(p.symbol(), p.company(), p.sector(), p.runId(), clock.instant());
        return "Approved. " + status();
    }

    /** Why the stock cannot join {@code list}: it is there already, the list is full, or its sector is. */
    private static Optional<String> refusal(Proposal p, List<WatchedSymbol> list) {
        if (list.stream().anyMatch(w -> w.symbol().equals(p.symbol()))) {
            return Optional.of(p.symbol() + " is on the watchlist already.");
        }
        if (list.size() >= PickRules.LIST_SIZE) {
            return Optional.of("The watchlist is full; " + p.symbol() + " was not added.");
        }
        if (list.stream().filter(w -> w.sector().equals(p.sector())).count() >= PickRules.MAX_PER_SECTOR) {
            return Optional.of("The watchlist already has " + PickRules.MAX_PER_SECTOR + " stocks of that sector; "
                    + p.symbol() + " was not added. The proposal stays open until the sector has room.");
        }
        return Optional.empty();
    }

    /** Declines one proposal, of the first list or a weekly change. */
    @Transactional
    public String decline(long pickId) {
        Proposal p = picks.find(pickId).orElse(null);
        if (p == null || !picks.decide(pickId, State.DECLINED, clock.instant())) {
            return answered(p);
        }
        long left = picks.pending().stream().filter(o -> o.runId() == p.runId()).count();
        return p.symbol() + " declined." + (left > 0 ? " Still waiting for your answer: " + left + "." : "");
    }

    /** What is watched now. */
    public String status() {
        String held = positions.findAll().stream().filter(p -> p.quantity().signum() > 0)
                .map(PositionStore.PaperPositionRow::secCode).collect(Collectors.joining(", "));
        String heldLine = held.isEmpty() ? "" : "\nHeld, always watched: " + held;
        if (!configured.symbols().isEmpty()) {
            return "Watching " + String.join(", ", configured.symbols())
                    + "\nThis list comes from WATCHLIST in the environment and overrides the approved one." + heldLine;
        }
        List<WatchedSymbol> active = watchlist.active();
        return (active.isEmpty() ? "The watchlist is empty." : "Watching " + active.size() + ": "
                + active.stream().map(WatchedSymbol::symbol).collect(Collectors.joining(", "))) + heldLine;
    }

    /** Proposals still waiting for an answer. */
    public List<Proposal> pending() {
        return picks.pending();
    }

    /** Whether the proposals make up a first list: approved together, not one by one. */
    public boolean firstList() {
        return watchlist.active().isEmpty();
    }

    private boolean held(String symbol) {
        return positions.find(symbol).map(p -> p.quantity().signum() > 0).orElse(false);
    }

    private static String answered(Proposal p) {
        return p == null ? "Unknown proposal; nothing changed."
                : p.symbol() + " was answered already or replaced by a newer proposal; nothing changed.";
    }
}
