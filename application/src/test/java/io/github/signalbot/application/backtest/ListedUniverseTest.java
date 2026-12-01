package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.ListedUniverse.Listing;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ListedUniverseTest {

    private static final LocalDate LISTED = LocalDate.of(2019, 3, 1);
    private static final LocalDate DELISTED = LocalDate.of(2022, 6, 30);

    private final ListedUniverse universe = new ListedUniverse(List.of(
            new Listing("GONE", LISTED, DELISTED),
            new Listing("STAY", LocalDate.of(2010, 1, 4), null)));

    @Test
    void delistedSymbolIsMemberOnlyWhileListed() {
        assertEquals(Set.of("GONE", "STAY"), universe.symbolsOn(LocalDate.of(2020, 1, 1)));
        assertEquals(Set.of("STAY"), universe.symbolsOn(LocalDate.of(2018, 12, 31)));
        assertEquals(Set.of("STAY"), universe.symbolsOn(LocalDate.of(2023, 1, 1)));
    }

    @Test
    void listingAndDelistingDaysAreInclusive() {
        assertTrue(universe.symbolsOn(LISTED).contains("GONE"));
        assertTrue(universe.symbolsOn(DELISTED).contains("GONE"));
        assertEquals(Set.of("STAY"), universe.symbolsOn(LISTED.minusDays(1)));
        assertEquals(Set.of("STAY"), universe.symbolsOn(DELISTED.plusDays(1)));
    }

    @Test
    void delistedCountCountsDelistingsInsideThePeriod() {
        ListedUniverse u = new ListedUniverse(List.of(
                new Listing("A", LocalDate.of(2015, 1, 2), LocalDate.of(2016, 5, 1)),
                new Listing("B", LocalDate.of(2015, 1, 2), LocalDate.of(2018, 1, 1)),
                new Listing("C", LocalDate.of(2015, 1, 2), LocalDate.of(2021, 12, 31)),
                new Listing("D", LocalDate.of(2015, 1, 2), LocalDate.of(2022, 1, 1)),
                new Listing("E", LocalDate.of(2015, 1, 2), null)));

        assertEquals(2, u.delistedCount(LocalDate.of(2018, 1, 1), LocalDate.of(2021, 12, 31)));
        assertEquals(4, u.delistedCount(LocalDate.of(2016, 1, 1), LocalDate.of(2025, 12, 31)));
        assertEquals(0, u.delistedCount(LocalDate.of(2023, 1, 1), LocalDate.of(2025, 12, 31)));
    }

    @Test
    void relistedSymbolCountsOnce() {
        ListedUniverse u = new ListedUniverse(List.of(
                new Listing("R", LocalDate.of(2015, 1, 2), LocalDate.of(2016, 1, 4)),
                new Listing("R", LocalDate.of(2017, 1, 3), LocalDate.of(2019, 1, 2))));

        assertEquals(1, u.delistedCount(LocalDate.of(2015, 1, 1), LocalDate.of(2020, 1, 1)));
        assertEquals(Set.of(), u.symbolsOn(LocalDate.of(2016, 6, 1)));
        assertEquals(Set.of("R"), u.symbolsOn(LocalDate.of(2018, 6, 1)));
    }

    @Test
    void delistedCountRefusesAReversedPeriod() {
        assertThrows(IllegalArgumentException.class,
                () -> universe.delistedCount(LocalDate.of(2022, 1, 1), LocalDate.of(2021, 1, 1)));
    }

    @Test
    void delistingBeforeListingIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Listing("BAD", LocalDate.of(2020, 1, 2), LocalDate.of(2020, 1, 1)));
        assertTrue(e.getMessage().contains("BAD"));
    }

    @Test
    void sameDayListingAndDelistingIsOneTradingDay() {
        LocalDate day = LocalDate.of(2020, 1, 2);
        ListedUniverse u = new ListedUniverse(List.of(new Listing("ONE", day, day)));
        assertEquals(Set.of("ONE"), u.symbolsOn(day));
        assertEquals(Set.of(), u.symbolsOn(day.plusDays(1)));
    }

    @Test
    void resultIsSortedWhateverTheInputOrder() {
        LocalDate since = LocalDate.of(2015, 1, 2);
        ListedUniverse u = new ListedUniverse(List.of(
                new Listing("MSFT", since, null),
                new Listing("AAPL", since, null),
                new Listing("ZM", since, null),
                new Listing("IBM", since, null)));

        SortedSet<String> members = u.symbolsOn(LocalDate.of(2020, 1, 2));
        assertEquals(List.of("AAPL", "IBM", "MSFT", "ZM"), List.copyOf(members));
    }

    @Test
    void resultIsUnmodifiable() {
        SortedSet<String> members = universe.symbolsOn(LocalDate.of(2020, 1, 1));
        assertThrows(UnsupportedOperationException.class, () -> members.add("NEW"));
    }

    @Test
    void emptyUniverseAnswersEmpty() {
        assertTrue(new ListedUniverse(List.of()).symbolsOn(LocalDate.of(2020, 1, 1)).isEmpty());
    }
}
