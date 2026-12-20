package io.github.signalbot.application.lab;

import io.github.signalbot.domain.model.DailyBar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The daily bars of one symbol, handed to a backtest rule only as of a given day, so the rule cannot see the future.
 *
 * <p>The bars must be sorted by date, oldest first, without duplicate dates; anything else is refused at
 * construction. A rule gets {@link #view(LocalDate)} and nothing else.
 */
public final class PointInTimeBars {

    private final List<DailyBar> bars;

    /**
     * @param bars the bars of one symbol, oldest first, one per date
     * @throws IllegalArgumentException if the list or a bar is null, the dates are not ascending, or a date repeats
     */
    public PointInTimeBars(List<DailyBar> bars) {
        if (bars == null) {
            throw new IllegalArgumentException("bars is null");
        }
        List<DailyBar> copy = new ArrayList<>(bars.size());
        LocalDate previous = null;
        for (DailyBar bar : bars) {
            if (bar == null) {
                throw new IllegalArgumentException("null bar at index " + copy.size());
            }
            if (previous != null) {
                int order = bar.date().compareTo(previous);
                if (order == 0) {
                    throw new IllegalArgumentException("duplicate bar date " + bar.date());
                }
                if (order < 0) {
                    throw new IllegalArgumentException(
                            "bars not sorted: " + bar.date() + " comes after " + previous);
                }
            }
            copy.add(bar);
            previous = bar.date();
        }
        this.bars = Collections.unmodifiableList(copy);
    }

    /**
     * @param asOf the last day the caller may see
     * @return the bars up to and including {@code asOf}
     */
    public BarView view(LocalDate asOf) {
        Objects.requireNonNull(asOf, "asOf");
        return new BarView(asOf, bars.subList(0, firstAfter(asOf)));
    }

    /** Binary search over the sorted, unique dates: the index of the first bar after {@code asOf}, or the size. */
    private int firstAfter(LocalDate asOf) {
        int low = 0;
        int high = bars.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (bars.get(mid).date().isAfter(asOf)) {
                high = mid;
            } else {
                low = mid + 1;
            }
        }
        return low;
    }

    /** What a rule sees on day {@code asOf}: nothing after it. */
    public static final class BarView {

        private final LocalDate asOf;
        private final List<DailyBar> bars;

        private BarView(LocalDate asOf, List<DailyBar> bars) {
            this.asOf = asOf;
            this.bars = bars;
        }

        /** @return the day this view is as of */
        public LocalDate asOf() {
            return asOf;
        }

        /** @return the bars up to and including {@link #asOf()}, oldest first, unmodifiable */
        public List<DailyBar> bars() {
            return bars;
        }

        /**
         * @param date a day not after {@link #asOf()}
         * @return the bar of that day
         * @throws IllegalStateException    if {@code date} is after {@link #asOf()} (a look into the future)
         * @throws IllegalArgumentException if there is no bar for {@code date}
         */
        public DailyBar on(LocalDate date) {
            Objects.requireNonNull(date, "date");
            if (date.isAfter(asOf)) {
                throw new IllegalStateException("bar of " + date + " requested in a view as of " + asOf);
            }
            for (int i = bars.size() - 1; i >= 0; i--) {
                DailyBar bar = bars.get(i);
                if (bar.date().equals(date)) {
                    return bar;
                }
                if (bar.date().isBefore(date)) {
                    break;
                }
            }
            throw new IllegalArgumentException("no bar on " + date + " (view as of " + asOf + ")");
        }
    }
}
