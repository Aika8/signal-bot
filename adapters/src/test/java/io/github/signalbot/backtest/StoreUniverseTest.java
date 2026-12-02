package io.github.signalbot.backtest;

import io.github.signalbot.backtest.HistoryStore.Series;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.MarketUniverse;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.annotation.Annotation;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoreUniverseTest {

    @TempDir
    Path tmp;

    private static DailyBar bar(String date, String close) {
        BigDecimal c = new BigDecimal(close);
        return new DailyBar(LocalDate.parse(date), c, c.add(BigDecimal.ONE), c.subtract(BigDecimal.ONE), c, 1_000L);
    }

    private static List<DailyBar> bars(String... dates) {
        return Arrays.stream(dates).map(d -> bar(d, "10")).toList();
    }

    private HistoryStore store() {
        return new HistoryStore(tmp.resolve("history"));
    }

    @Test
    void isAMarketUniverse() {
        assertTrue(MarketUniverse.class.isAssignableFrom(StoreUniverse.class));
    }

    @Test
    void membersAreTheSymbolsWithABarOnTheDay() {
        HistoryStore store = store();
        store.replace("AAA", bars("2024-01-02", "2024-01-03", "2024-01-04"), bars("2024-01-02", "2024-01-03", "2024-01-04"));
        store.replace("BBB", bars("2024-01-03", "2024-01-04"), bars("2024-01-03", "2024-01-04"));
        store.replace("CCC", bars("2024-01-02", "2024-01-04"), bars("2024-01-02", "2024-01-04"));

        StoreUniverse universe = new StoreUniverse(store);

        assertEquals(List.of("AAA", "CCC"), List.copyOf(universe.symbolsOn(LocalDate.parse("2024-01-02"))));
        assertEquals(List.of("AAA", "BBB"), List.copyOf(universe.symbolsOn(LocalDate.parse("2024-01-03"))));
        assertEquals(List.of("AAA", "BBB", "CCC"), List.copyOf(universe.symbolsOn(LocalDate.parse("2024-01-04"))));
    }

    @Test
    void aSymbolWhoseFileEndsBeforeTheDayIsNotAMember() {
        HistoryStore store = store();
        store.replace("OLD", bars("2024-01-02", "2024-01-03"), bars("2024-01-02", "2024-01-03"));
        store.replace("NEW", bars("2024-01-02", "2024-01-03", "2024-01-04"), bars("2024-01-02", "2024-01-03", "2024-01-04"));

        StoreUniverse universe = new StoreUniverse(store);

        assertEquals(Set.of("NEW"), universe.symbolsOn(LocalDate.parse("2024-01-04")));
        assertTrue(universe.symbolsOn(LocalDate.parse("2024-01-05")).isEmpty());
    }

    @Test
    void aDayBeforeAllHistoryHasNoMembers() {
        HistoryStore store = store();
        store.replace("AAA", bars("2024-01-02"), bars("2024-01-02"));

        assertTrue(new StoreUniverse(store).symbolsOn(LocalDate.parse("2023-12-29")).isEmpty());
    }

    @Test
    void membershipFollowsTheAdjustedSeries() {
        HistoryStore store = store();
        store.replace("RAWONLY", Series.RAW, bars("2024-01-02"));
        store.replace("AAA", bars("2024-01-02"), bars("2024-01-02"));

        assertEquals(Set.of("AAA"), new StoreUniverse(store).symbolsOn(LocalDate.parse("2024-01-02")));
    }

    @Test
    void theBenchmarkIsNotAMember() {
        HistoryStore store = store();
        store.replaceBenchmark(bars("2024-01-02"));
        store.replace("AAA", bars("2024-01-02"), bars("2024-01-02"));

        assertEquals(Set.of("AAA"), new StoreUniverse(store).symbolsOn(LocalDate.parse("2024-01-02")));
    }

    @Test
    void lastDayIsTheNewestStoredDate() {
        HistoryStore store = store();
        store.replace("AAA", bars("2024-01-02", "2024-01-05"), bars("2024-01-02", "2024-01-05"));
        store.replace("BBB", bars("2024-01-02", "2024-01-08"), bars("2024-01-02", "2024-01-08"));
        store.replace("CCC", bars("2024-01-03"), bars("2024-01-03"));

        assertEquals(LocalDate.parse("2024-01-08"), new StoreUniverse(store).lastDay());
    }

    @Test
    void anEmptyStoreThrows() {
        StoreUniverse universe = new StoreUniverse(store());

        assertThrows(SourceFailureException.class, () -> universe.symbolsOn(LocalDate.parse("2024-01-02")));
        assertThrows(SourceFailureException.class, universe::lastDay);
    }

    @Test
    void aStoreWithFilesButNoBarsThrows() {
        HistoryStore store = store();
        store.replace("AAA", List.of(), List.of());

        StoreUniverse universe = new StoreUniverse(store);

        assertThrows(SourceFailureException.class, () -> universe.symbolsOn(LocalDate.parse("2024-01-02")));
        assertThrows(SourceFailureException.class, universe::lastDay);
    }

    @Test
    void aDamagedFileThrowsInsteadOfShrinkingTheUniverse() throws Exception {
        HistoryStore store = store();
        store.replace("AAA", bars("2024-01-02"), bars("2024-01-02"));
        Files.writeString(store.root().resolve("BBB.csv"),
                "symbol,date,open,high,low,close,volume\nBBB,not-a-date,1,1,1,1,1\n", StandardCharsets.UTF_8);

        StoreUniverse universe = new StoreUniverse(store);

        assertThrows(SourceFailureException.class, () -> universe.symbolsOn(LocalDate.parse("2024-01-02")));
    }

    @Test
    void theReturnedSetIsSortedAndUnmodifiable() {
        HistoryStore store = store();
        store.replace("ZZZ", bars("2024-01-02"), bars("2024-01-02"));
        store.replace("AAA", bars("2024-01-02"), bars("2024-01-02"));

        var members = new StoreUniverse(store).symbolsOn(LocalDate.parse("2024-01-02"));

        assertEquals(List.of("AAA", "ZZZ"), List.copyOf(members));
        assertThrows(UnsupportedOperationException.class, () -> members.add("BBB"));
    }

    @Test
    void hasNoSpringAnnotation() {
        for (Annotation a : StoreUniverse.class.getAnnotations()) {
            assertFalse(a.annotationType().getName().startsWith("org.springframework"),
                    "Spring annotation on StoreUniverse: " + a);
        }
    }
}
