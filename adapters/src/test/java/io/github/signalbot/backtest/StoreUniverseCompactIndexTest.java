package io.github.signalbot.backtest;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoreUniverseCompactIndexTest {

    @TempDir
    Path tmp;

    private static DailyBar bar(LocalDate date) {
        BigDecimal c = new BigDecimal("10");
        return new DailyBar(date, c, c.add(BigDecimal.ONE), c.subtract(BigDecimal.ONE), c, 1_000L);
    }

    private static List<DailyBar> bars(List<LocalDate> dates) {
        return dates.stream().map(StoreUniverseCompactIndexTest::bar).toList();
    }

    private static List<LocalDate> dates(String... isoDates) {
        return Arrays.stream(isoDates).map(LocalDate::parse).toList();
    }

    @Test
    void membershipAndLastDayMatchTheStoredDatesAcrossOverlapsAndGaps() {
        Map<String, List<LocalDate>> stored = new LinkedHashMap<>();
        // Overlapping ranges, gaps inside a series, a series that ends early, one that starts late,
        // one whose only bar is a day no other symbol has, and dates across a year boundary.
        stored.put("AAA", dates("2023-12-28", "2023-12-29", "2024-01-02", "2024-01-03", "2024-01-04", "2024-01-05"));
        stored.put("BBB", dates("2024-01-02", "2024-01-04", "2024-01-08"));
        stored.put("CCC", dates("2023-12-27", "2023-12-28"));
        stored.put("DDD", dates("2024-01-05", "2024-01-08", "2024-01-09"));
        stored.put("EEE", dates("2024-01-06"));
        stored.put("FFF", dates("2023-12-29", "2024-01-03", "2024-01-09"));

        HistoryStore store = new HistoryStore(tmp.resolve("history"));
        stored.forEach((symbol, ds) -> store.replace(symbol, bars(ds), bars(ds)));
        StoreUniverse universe = new StoreUniverse(store);

        for (LocalDate day = LocalDate.parse("2023-12-20"); !day.isAfter(LocalDate.parse("2024-01-15"));
                day = day.plusDays(1)) {
            TreeSet<String> expected = new TreeSet<>();
            for (Map.Entry<String, List<LocalDate>> e : stored.entrySet()) {
                if (e.getValue().contains(day)) {
                    expected.add(e.getKey());
                }
            }
            assertEquals(new ArrayList<>(expected), new ArrayList<>(universe.symbolsOn(day)), "members on " + day);
        }
        assertEquals(LocalDate.parse("2024-01-09"), universe.lastDay());
    }

    @Test
    void aSymbolWithOneBarIsAMemberOnlyThatDay() {
        HistoryStore store = new HistoryStore(tmp.resolve("history"));
        store.replace("AAA", bars(dates("2024-01-02", "2024-01-03", "2024-01-04")),
                bars(dates("2024-01-02", "2024-01-03", "2024-01-04")));
        store.replace("ONE", bars(dates("2024-01-03")), bars(dates("2024-01-03")));

        StoreUniverse universe = new StoreUniverse(store);

        assertFalse(universe.symbolsOn(LocalDate.parse("2024-01-02")).contains("ONE"));
        assertTrue(universe.symbolsOn(LocalDate.parse("2024-01-03")).contains("ONE"));
        assertFalse(universe.symbolsOn(LocalDate.parse("2024-01-04")).contains("ONE"));
        assertEquals(LocalDate.parse("2024-01-04"), universe.lastDay());
    }

    @Test
    void theIndexHoldsNoCollectionOfDatesPerSymbol() throws Exception {
        Class<?> index = Class.forName(StoreUniverse.class.getName() + "$Index");
        assertTrue(index.isRecord(), "Index is expected to be a record");
        for (RecordComponent c : index.getRecordComponents()) {
            assertFalse(Collection.class.isAssignableFrom(c.getType()) || Map.class.isAssignableFrom(c.getType()),
                    "Index keeps a collection: " + c);
            assertFalse(c.getType().isArray() && c.getType().getComponentType() == LocalDate.class,
                    "Index keeps a LocalDate per entry: " + c);
        }
    }
}
