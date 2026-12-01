package io.github.signalbot.application.backtest;

import io.github.signalbot.domain.port.MarketUniverse;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * A {@link MarketUniverse} from a fixed list of listings: a symbol is a member on every day from its listing date to
 * its delisting date, both inclusive (the delisting date is its last trading day); a listing without a delisting date
 * is still listed. A symbol may appear in several listings (a relisting); it is a member while any of them covers the
 * day. Pure: no I/O, no clock.
 */
public final class ListedUniverse implements MarketUniverse {

    /** One listing period of a symbol; {@code delisted} is null while the symbol is still listed. */
    public record Listing(String symbol, LocalDate listed, LocalDate delisted) {
        public Listing {
            Objects.requireNonNull(symbol, "symbol");
            Objects.requireNonNull(listed, "listed");
            if (symbol.isBlank()) {
                throw new IllegalArgumentException("blank symbol");
            }
            if (delisted != null && delisted.isBefore(listed)) {
                throw new IllegalArgumentException(
                        symbol + " delisted " + delisted + " before it was listed " + listed);
            }
        }

        boolean covers(LocalDate day) {
            return !day.isBefore(listed) && (delisted == null || !day.isAfter(delisted));
        }
    }

    private final List<Listing> listings;

    public ListedUniverse(List<Listing> listings) {
        Objects.requireNonNull(listings, "listings");
        this.listings = List.copyOf(listings);
    }

    @Override
    public SortedSet<String> symbolsOn(LocalDate day) {
        Objects.requireNonNull(day, "day");
        TreeSet<String> members = new TreeSet<>();
        for (Listing listing : listings) {
            if (listing.covers(day)) {
                members.add(listing.symbol());
            }
        }
        return Collections.unmodifiableSortedSet(members);
    }

    /**
     * Counts the distinct symbols with a delisting date inside {@code [start, end]}, both inclusive — the companies a
     * universe of today's listings would miss for that period (D-010 §5).
     */
    public int delistedCount(LocalDate start, LocalDate end) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("period ends " + end + " before it starts " + start);
        }
        TreeSet<String> delisted = new TreeSet<>();
        for (Listing listing : listings) {
            LocalDate d = listing.delisted();
            if (d != null && !d.isBefore(start) && !d.isAfter(end)) {
                delisted.add(listing.symbol());
            }
        }
        return delisted.size();
    }
}
