package io.github.signalbot.backtest;

import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.MarketUniverse;
import io.github.signalbot.domain.port.SourceFailureException;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A {@link MarketUniverse} from the local {@link HistoryStore} (D-010 §5): on day D the members are the stored
 * symbols whose split-adjusted series has a bar dated D. A symbol whose file ends before D, starts after D or skips D
 * is not a member that day.
 *
 * <p>The store holds what the loader fetched from today's list of tradable symbols, so companies delisted before the
 * load are missing and every result built on this universe is biased upwards (D-010 §5).
 *
 * <p>The store is read once, on the first call, and kept as an index: a backtest asks for every day of its period,
 * and rereading every file per day would not finish. The index is compact: every distinct stored date once, in a
 * sorted calendar, and per symbol a {@link BitSet} over the calendar positions, instead of a date object per bar. Bars written to the store after that first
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
        Index idx = index();
        TreeSet<String> members = new TreeSet<>();
        int position = Arrays.binarySearch(idx.calendar, day.toEpochDay());
        if (position >= 0) {
            for (int i = 0; i < idx.symbols.length; i++) {
                if (idx.presence[i].get(position)) {
                    members.add(idx.symbols[i]);
                }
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
        // First pass: each symbol's dates as epoch days (an int per bar, not a LocalDate object), plus the set of
        // distinct dates, which is only the trading calendar.
        Map<String, int[]> daysBySymbol = new TreeMap<>();
        TreeSet<Long> distinct = new TreeSet<>();
        for (String symbol : store.symbols()) {
            List<DailyBar> bars = store.adjusted(symbol);
            if (bars.isEmpty()) {
                continue;
            }
            int[] days = new int[bars.size()];
            for (int i = 0; i < days.length; i++) {
                long epochDay = bars.get(i).date().toEpochDay();
                days[i] = Math.toIntExact(epochDay);
                distinct.add(epochDay);
            }
            daysBySymbol.put(symbol, days);
        }
        if (distinct.isEmpty()) {
            throw new SourceFailureException(SOURCE, "no split-adjusted bars stored under " + store.root()
                    + "; load the history first");
        }
        // Second pass: one sorted calendar shared by all symbols, and per symbol a bit per calendar position.
        long[] calendar = distinct.stream().mapToLong(Long::longValue).toArray();
        String[] symbols = new String[daysBySymbol.size()];
        BitSet[] presence = new BitSet[symbols.length];
        int i = 0;
        for (Map.Entry<String, int[]> e : daysBySymbol.entrySet()) {
            BitSet bits = new BitSet(calendar.length);
            for (int day : e.getValue()) {
                bits.set(Arrays.binarySearch(calendar, day));
            }
            symbols[i] = e.getKey();
            presence[i] = bits;
            i++;
        }
        LocalDate lastDay = LocalDate.ofEpochDay(calendar[calendar.length - 1]);
        return new Index(calendar, symbols, presence, lastDay);
    }

    /**
     * {@code calendar} holds every distinct stored date once, as sorted epoch days; bit {@code p} of
     * {@code presence[i]} says whether {@code symbols[i]} has a bar on {@code calendar[p]}.
     */
    private record Index(long[] calendar, String[] symbols, BitSet[] presence, LocalDate lastDay) {
    }
}
