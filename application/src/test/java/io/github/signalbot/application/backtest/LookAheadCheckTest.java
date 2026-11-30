package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-003: an entry rule sees nothing after the day it decides on (D-010 §3). */
class LookAheadCheckTest {

    private static final LocalDate START = LocalDate.of(2026, 11, 2);
    private static final LocalDate DAY = START.plusDays(4);   // bars on START..START+9: 5 up to DAY, 5 after
    private static final long SEED = 42L;

    private static DailyBar bar(LocalDate date, String close) {
        BigDecimal c = new BigDecimal(close);
        return new DailyBar(date, c, c, c, c, 1000);
    }

    /** Ten bars from START, closes first, first + step, …; modifiable. */
    private static List<DailyBar> series(int first, int step) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            bars.add(bar(START.plusDays(i), String.valueOf(first + i * step)));
        }
        return bars;
    }

    private final Map<String, List<DailyBar>> adjusted = new TreeMap<>(Map.of(
            "AAA", series(10, 1), "BBB", series(50, -1), "CCC", series(30, 2)));
    private final Map<String, List<DailyBar>> raw = new TreeMap<>(Map.of(
            "AAA", series(20, 2), "BBB", series(50, -1), "CCC", series(30, 2)));

    /** Ranks every symbol by its last adjusted close, keeps those with a raw close ≥ 25; reads only its inputs. */
    private static final class HonestRule implements EntryRule {
        @Override
        public String id() {
            return "HONEST";
        }

        @Override
        public Map<String, String> parameters() {
            return Map.of("minRawClose", "25");
        }

        @Override
        public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
            List<Candidate> out = new ArrayList<>();
            inputs.forEach((symbol, in) -> {
                List<DailyBar> adj = in.adjusted().bars();
                assertTrue(adj.get(adj.size() - 1).date().compareTo(day) <= 0, "view reaches past " + day);
                BigDecimal rawClose = in.raw().on(day).close();
                if (rawClose.compareTo(new BigDecimal("25")) >= 0) {
                    out.add(new Candidate(symbol, in.adjusted().on(day).close(), "raw close " + rawClose));
                }
            });
            out.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
            return out;
        }
    }

    /** Honest on every symbol except one, whose next adjusted bar it reads from the full lists it kept. */
    private static final class PeekingRule implements EntryRule {
        private final Map<String, List<DailyBar>> full;
        private final String peeked;

        PeekingRule(Map<String, List<DailyBar>> full, String peeked) {
            this.full = full;
            this.peeked = peeked;
        }

        @Override
        public String id() {
            return "PEEK";
        }

        @Override
        public Map<String, String> parameters() {
            return Map.of();
        }

        @Override
        public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
            List<Candidate> out = new ArrayList<>(new HonestRule().rank(day, inputs));
            BigDecimal tomorrow = full.get(peeked).stream()
                    .filter(b -> b.date().isAfter(day)).findFirst().orElseThrow().close();
            out.add(new Candidate(peeked + "-next", tomorrow, "peeked at " + peeked));
            return out;
        }
    }

    @Test
    void ruleThatReadsOnlyItsInputsPasses() {
        LookAheadCheck.assertNoLookAhead(new HonestRule(), adjusted, raw, DAY, SEED);
    }

    @Test
    void honestRuleSeesBothSeriesAsOfTheDay() {
        // on DAY (index 4): adjusted AAA 14, BBB 46, CCC 38; raw AAA 28, BBB 46, CCC 38 — all ≥ 25
        Map<String, RuleInput> inputs = new TreeMap<>();
        adjusted.forEach((s, bars) -> inputs.put(s, new RuleInput(
                new PointInTimeBars(bars).view(DAY), new PointInTimeBars(raw.get(s)).view(DAY))));
        List<Candidate> ranked = new HonestRule().rank(DAY, inputs);
        assertEquals(List.of("BBB", "CCC", "AAA"), ranked.stream().map(Candidate::symbol).toList());
        assertEquals(0, new BigDecimal("14").compareTo(ranked.get(2).score()));
        assertEquals("raw close 28", ranked.get(2).reason());
    }

    @Test
    void ruleThatKeepsTheFullAdjustedListsFailsNamingSymbolAndDay() {
        AssertionError e = assertThrows(AssertionError.class, () ->
                LookAheadCheck.assertNoLookAhead(new PeekingRule(adjusted, "BBB"), adjusted, raw, DAY, SEED));
        assertTrue(e.getMessage().contains("bars of BBB after " + DAY), e.getMessage());
        assertTrue(e.getMessage().contains("PEEK"), e.getMessage());
    }

    @Test
    void ruleThatKeepsTheFullRawListsFailsNamingSymbolAndDay() {
        AssertionError e = assertThrows(AssertionError.class, () ->
                LookAheadCheck.assertNoLookAhead(new PeekingRule(raw, "CCC"), adjusted, raw, DAY, SEED));
        assertTrue(e.getMessage().contains("bars of CCC after " + DAY), e.getMessage());
    }

    @Test
    void theCallersListsAreRestoredAfterTheCheckEvenWhenItFails() {
        Map<String, List<DailyBar>> adjustedBefore = deepCopy(adjusted);
        Map<String, List<DailyBar>> rawBefore = deepCopy(raw);

        LookAheadCheck.assertNoLookAhead(new HonestRule(), adjusted, raw, DAY, SEED);
        assertThrows(AssertionError.class, () ->
                LookAheadCheck.assertNoLookAhead(new PeekingRule(adjusted, "AAA"), adjusted, raw, DAY, SEED));

        assertEquals(adjustedBefore, adjusted);
        assertEquals(rawBefore, raw);
    }

    @Test
    void everyBarAfterTheDayIsReplacedAndNoneBefore() {
        List<List<DailyBar>> seen = new ArrayList<>();
        EntryRule recorder = new EntryRule() {
            @Override
            public String id() {
                return "RECORDER";
            }

            @Override
            public Map<String, String> parameters() {
                return Map.of();
            }

            @Override
            public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
                seen.add(List.copyOf(adjusted.get("CCC")));
                seen.add(List.copyOf(raw.get("AAA")));
                return List.of();
            }
        };
        LookAheadCheck.assertNoLookAhead(recorder, adjusted, raw, DAY, SEED);

        // calls: original, original again, all futures replaced
        List<DailyBar> origAdj = seen.get(0);
        List<DailyBar> replacedAdj = seen.get(4);
        List<DailyBar> origRaw = seen.get(1);
        List<DailyBar> replacedRaw = seen.get(5);
        for (int i = 0; i < 10; i++) {
            boolean after = origAdj.get(i).date().isAfter(DAY);
            assertEquals(origAdj.get(i).date(), replacedAdj.get(i).date());
            assertEquals(!after, origAdj.get(i).equals(replacedAdj.get(i)), "adjusted index " + i);
            assertEquals(!after, origRaw.get(i).equals(replacedRaw.get(i)), "raw index " + i);
        }
    }

    @Test
    void sameSeedReplacesWithTheSameBars() {
        List<List<DailyBar>> seen = new ArrayList<>();
        EntryRule recorder = new EntryRule() {
            @Override
            public String id() {
                return "RECORDER";
            }

            @Override
            public Map<String, String> parameters() {
                return Map.of();
            }

            @Override
            public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
                seen.add(List.copyOf(adjusted.get("BBB")));
                return List.of();
            }
        };
        LookAheadCheck.assertNoLookAhead(recorder, adjusted, raw, DAY, SEED);
        LookAheadCheck.assertNoLookAhead(recorder, adjusted, raw, DAY, SEED);
        assertEquals(seen.get(2), seen.get(5));
    }

    @Test
    void ruleThatAnswersDifferentlyOnTheSameBarsFails() {
        AtomicInteger calls = new AtomicInteger();
        EntryRule flaky = new EntryRule() {
            @Override
            public String id() {
                return "FLAKY";
            }

            @Override
            public Map<String, String> parameters() {
                return Map.of();
            }

            @Override
            public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
                return List.of(new Candidate("AAA", BigDecimal.valueOf(calls.incrementAndGet()), "call"));
            }
        };
        AssertionError e = assertThrows(AssertionError.class, () ->
                LookAheadCheck.assertNoLookAhead(flaky, adjusted, raw, DAY, SEED));
        assertTrue(e.getMessage().contains("not deterministic on " + DAY), e.getMessage());
    }

    @Test
    void differentSymbolsInTheTwoMapsAreRefused() {
        raw.remove("CCC");
        assertThrows(IllegalArgumentException.class, () ->
                LookAheadCheck.assertNoLookAhead(new HonestRule(), adjusted, raw, DAY, SEED));
    }

    @Test
    void unmodifiableListsAreRefusedNamingTheSymbol() {
        adjusted.put("BBB", List.copyOf(adjusted.get("BBB")));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () ->
                LookAheadCheck.assertNoLookAhead(new HonestRule(), adjusted, raw, DAY, SEED));
        assertTrue(e.getMessage().contains("BBB"), e.getMessage());
        assertEquals(series(10, 1), adjusted.get("AAA"));   // AAA's replaced bars were put back
    }

    @Test
    void ruleInputRefusesViewsOfDifferentDays() {
        PointInTimeBars bars = new PointInTimeBars(adjusted.get("AAA"));
        assertThrows(IllegalArgumentException.class, () -> new RuleInput(bars.view(DAY), bars.view(DAY.plusDays(1))));
        assertThrows(NullPointerException.class, () -> new RuleInput(null, bars.view(DAY)));
    }

    @Test
    void candidateRefusesBlankSymbolAndMissingFields() {
        assertThrows(IllegalArgumentException.class, () -> new Candidate(" ", BigDecimal.ONE, "r"));
        assertThrows(IllegalArgumentException.class, () -> new Candidate("AAA", null, "r"));
        assertThrows(IllegalArgumentException.class, () -> new Candidate("AAA", BigDecimal.ONE, null));
    }

    private static Map<String, List<DailyBar>> deepCopy(Map<String, List<DailyBar>> source) {
        Map<String, List<DailyBar>> copy = new TreeMap<>();
        source.forEach((s, bars) -> copy.put(s, List.copyOf(bars)));
        return copy;
    }
}
