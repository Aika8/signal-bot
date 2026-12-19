package io.github.signalbot.application.backtest;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AUTO-20261130-11: the look-ahead check also catches a rule that peeks at whether future bars exist. */
class LookAheadFutureExistenceTest {

    private static final LocalDate START = LocalDate.of(2026, 11, 2);
    private static final LocalDate DAY = START.plusDays(4);   // index 4: bars up to DAY are indices 0..4
    private static final long SEED = 7L;
    private static final int MIN_FUTURE_BARS = 3;

    private static DailyBar bar(LocalDate date, int close) {
        BigDecimal c = BigDecimal.valueOf(close);
        return new DailyBar(date, c, c, c, c, 1000);
    }

    /** {@code count} bars from START with closes first, first + 1, …; modifiable. */
    private static List<DailyBar> series(int count, int first) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            bars.add(bar(START.plusDays(i), first + i));
        }
        return bars;
    }

    // AAA and CCC stop trading 2 bars after DAY, BBB trades 5 more bars
    private final Map<String, List<DailyBar>> adjusted = new TreeMap<>(Map.of(
            "AAA", series(7, 10), "BBB", series(10, 40), "CCC", series(7, 70)));
    private final Map<String, List<DailyBar>> raw = new TreeMap<>(Map.of(
            "AAA", series(7, 10), "BBB", series(10, 40), "CCC", series(7, 70)));

    /** Ranks by last adjusted close, reading only its inputs. */
    private static List<Candidate> honest(LocalDate day, Map<String, RuleInput> inputs) {
        List<Candidate> out = new ArrayList<>();
        inputs.forEach((symbol, in) -> out.add(new Candidate(symbol, in.adjusted().on(day).close(), "close")));
        out.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
        return out;
    }

    private static EntryRule rule(String id, RankFn fn) {
        return new EntryRule() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public Map<String, String> parameters() {
                return Map.of();
            }

            @Override
            public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
                return fn.rank(day, inputs);
            }
        };
    }

    @FunctionalInterface
    private interface RankFn {
        List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs);
    }

    /** Kept the full lists; drops a symbol that has fewer than N bars after the day (survivorship look-ahead). */
    private EntryRule survivorRule() {
        Map<String, List<DailyBar>> full = adjusted;
        return rule("SURVIVOR", (day, inputs) -> honest(day, inputs).stream()
                .filter(c -> full.get(c.symbol()).stream().filter(b -> b.date().isAfter(day)).count()
                        >= MIN_FUTURE_BARS)
                .toList());
    }

    @Test
    void ruleThatDropsSymbolsWithoutEnoughFutureBarsFailsNamingSymbolAndDay() {
        AssertionError e = assertThrows(AssertionError.class, () ->
                LookAheadCheck.assertNoLookAhead(survivorRule(), adjusted, raw, DAY, SEED));
        assertTrue(e.getMessage().contains("bars of BBB after " + DAY), e.getMessage());
        assertTrue(e.getMessage().contains("SURVIVOR"), e.getMessage());
        assertTrue(e.getMessage().contains("removed"), e.getMessage());
    }

    @Test
    void ruleThatReadsOnlyItsInputsStillPassesWithUnevenFutures() {
        LookAheadCheck.assertNoLookAhead(rule("HONEST", LookAheadFutureExistenceTest::honest), adjusted, raw, DAY,
                SEED);
    }

    @Test
    void ruleThatFailsWhenTheFutureIsGoneIsReportedAsLookAheadNamingSymbol() {
        Map<String, List<DailyBar>> full = raw;
        EntryRule nextBar = rule("NEXT", (day, inputs) -> {
            List<Candidate> out = new ArrayList<>(honest(day, inputs));
            boolean hasNext = full.get("CCC").stream().anyMatch(b -> b.date().isAfter(day));
            if (!hasNext) {
                throw new IllegalStateException("CCC has no next bar");
            }
            return out;
        });
        AssertionError e = assertThrows(AssertionError.class, () ->
                LookAheadCheck.assertNoLookAhead(nextBar, adjusted, raw, DAY, SEED));
        assertTrue(e.getMessage().contains("bars of CCC after " + DAY), e.getMessage());
        assertTrue(e.getCause() instanceof IllegalStateException, String.valueOf(e.getCause()));
    }

    @Test
    void theCallersListsAreRestoredAfterTheRemovalPassEvenWhenItFails() {
        Map<String, List<DailyBar>> adjustedBefore = deepCopy(adjusted);
        Map<String, List<DailyBar>> rawBefore = deepCopy(raw);

        assertThrows(AssertionError.class, () ->
                LookAheadCheck.assertNoLookAhead(survivorRule(), adjusted, raw, DAY, SEED));
        LookAheadCheck.assertNoLookAhead(rule("HONEST", LookAheadFutureExistenceTest::honest), adjusted, raw, DAY,
                SEED);

        assertEquals(adjustedBefore, adjusted);
        assertEquals(rawBefore, raw);
    }

    @Test
    void theRemovalPassRemovesEveryBarAfterTheDayAndNoneBefore() {
        List<List<DailyBar>> seen = new ArrayList<>();
        EntryRule recorder = rule("RECORDER", (day, inputs) -> {
            seen.add(List.copyOf(adjusted.get("BBB")));
            seen.add(List.copyOf(raw.get("AAA")));
            return List.of();
        });
        LookAheadCheck.assertNoLookAhead(recorder, adjusted, raw, DAY, SEED);

        List<DailyBar> lastAdj = seen.get(seen.size() - 2);
        List<DailyBar> lastRaw = seen.get(seen.size() - 1);
        assertEquals(series(10, 40).subList(0, 5), lastAdj);
        assertEquals(series(7, 10).subList(0, 5), lastRaw);
        assertFalse(lastAdj.stream().anyMatch(b -> b.date().isAfter(DAY)));
    }

    @Test
    void listsThatCannotBeShortenedAreRefusedNamingTheSymbol() {
        // a fixed-size list allows the replacement pass (set) but not the removal pass
        adjusted.put("BBB", Arrays.asList(series(10, 40).toArray(new DailyBar[0])));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () ->
                LookAheadCheck.assertNoLookAhead(rule("HONEST", LookAheadFutureExistenceTest::honest), adjusted,
                        raw, DAY, SEED));
        assertTrue(e.getMessage().contains("BBB"), e.getMessage());
        assertEquals(series(7, 10), adjusted.get("AAA"));   // AAA's removed bars were put back
        assertEquals(series(7, 10), raw.get("AAA"));
    }

    private static Map<String, List<DailyBar>> deepCopy(Map<String, List<DailyBar>> source) {
        Map<String, List<DailyBar>> copy = new TreeMap<>();
        source.forEach((s, bars) -> copy.put(s, List.copyOf(bars)));
        return copy;
    }
}
