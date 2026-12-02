package io.github.signalbot.backtest;

import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.MarketUniverse;
import io.github.signalbot.domain.port.SourceFailureException;

import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * A {@link MarketUniverse} from the local {@link HistoryStore} (D-010 §5): on day D the members are the stored
 * symbols whose split-adjusted series has a bar dated D. A symbol whose file ends before D, starts after D or skips D
 * is not a member that day.
 *
 * <p>The store holds what the loader fetched from today's list of tradable symbols, so companies delisted before the
 * load are missing and every result built on this universe is biased upwards (D-010 §5).
 *
 * <p>The store is read once, on the first call, and kept as an index of dates per symbol: a backtest asks for every
 * day of its period, and rereading every file per day would not finish. Bars written to the store after that first
 * call are not seen by this instance; build a new one after a load.
 *
 * <p>A store without a single stored bar throws {@link SourceFailureException} (D-001): the backtest has no history,
 * which is a failure, not "no symbols that day". A damaged file throws it as well, from {@link HistoryStore}.
 *
 * <p>Plain class, no Spring bean.
 */
public final class StoreUniverse implements MarketUniverse {

    private static final String SOURCE = "history";

    private final HistoryStore store;
    private Index index;

    public StoreUniverse(HistoryStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    @Override
    public SortedSet<String> symbolsOn(LocalDate day) {
        Objects.requireNonNull(day, "day");
        TreeSet<String> members = new TreeSet<>();
        for (Map.Entry<String, Set<LocalDate>> e : index().datesBySymbol.entrySet()) {
            if (e.getValue().contains(day)) {
                members.add(e.getKey());
            }
        }
        return Collections.unmodifiableSortedSet(members);
    }

    /**
     * The newest date with a stored split-adjusted bar, across all symbols.
     *
     * @throws SourceFailureException if the store holds no bar at all, or a file is damaged
     */
    public LocalDate lastDay() {
        return index().lastDay;
    }

    private synchronized Index index() {
        if (index == null) {
            index = load();
        }
        return index;
    }

    private Index load() {
        Map<String, Set<LocalDate>> datesBySymbol = new HashMap<>();
        LocalDate lastDay = null;
        for (String symbol : store.symbols()) {
            List<DailyBar> bars = store.adjusted(symbol);
            if (bars.isEmpty()) {
                continue;
            }
            Set<LocalDate> dates = new HashSet<>();
            for (DailyBar bar : bars) {
                dates.add(bar.date());
                if (lastDay == null || bar.date().isAfter(lastDay)) {
                    lastDay = bar.date();
                }
            }
            datesBySymbol.put(symbol, dates);
        }
        if (lastDay == null) {
            throw new SourceFailureException(SOURCE, "no split-adjusted bars stored under " + store.root()
                    + "; load the history first");
        }
        return new Index(Map.copyOf(datesBySymbol), lastDay);
    }

    private record Index(Map<String, Set<LocalDate>> datesBySymbol, LocalDate lastDay) {
    }
}
