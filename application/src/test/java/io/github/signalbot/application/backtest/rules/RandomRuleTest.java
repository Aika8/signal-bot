package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.LookAheadCheck;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-004: R0, random entry with a seed — the control (D-010 §7). */
class RandomRuleTest {

    private static final LocalDate START = LocalDate.of(2026, 11, 2);
    private static final LocalDate DAY = START.plusDays(5);
    private static final LocalDate OTHER_DAY = START.plusDays(6);
    private static final List<String> SYMBOLS = List.of(
            "AAA", "BBB", "CCC", "DDD", "EEE", "FFF", "GGG", "HHH", "III", "JJJ");

    private static DailyBar bar(LocalDate date, int close) {
        BigDecimal c = BigDecimal.valueOf(close);
        return new DailyBar(date, c, c, c, c, 1000);
    }

    /** Ten bars from START, modifiable. */
    private static List<DailyBar> series(int first) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            bars.add(bar(START.plusDays(i), first + i));
        }
        return bars;
    }

    private static Map<String, List<DailyBar>> bars() {
        Map<String, List<DailyBar>> out = new TreeMap<>();
        for (int i = 0; i < SYMBOLS.size(); i++) {
            out.put(SYMBOLS.get(i), series(10 + i));
        }
        return out;
    }

    private static Map<String, RuleInput> inputs(Map<String, List<DailyBar>> bars, LocalDate day,
                                                 List<String> order) {
        Map<String, RuleInput> out = new LinkedHashMap<>();
        for (String symbol : order) {
            PointInTimeBars p = new PointInTimeBars(bars.get(symbol));
            out.put(symbol, new RuleInput(p.view(day), p.view(day)));
        }
        return out;
    }

    private static List<String> symbols(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::symbol).toList();
    }

    @Test
    void sameSeedAndDayGiveSameCandidatesWhateverWasRankedBefore() {
        Map<String, List<DailyBar>> bars = bars();
        RandomRule fresh = new RandomRule(7L);
        List<Candidate> expected = fresh.rank(DAY, inputs(bars, DAY, SYMBOLS));

        RandomRule used = new RandomRule(7L);
        used.rank(OTHER_DAY, inputs(bars, OTHER_DAY, SYMBOLS));
        used.rank(START.plusDays(2), inputs(bars, START.plusDays(2), SYMBOLS));
        used.rank(OTHER_DAY, inputs(bars, OTHER_DAY, SYMBOLS));

        assertEquals(expected, used.rank(DAY, inputs(bars, DAY, SYMBOLS)));
        assertEquals(expected, fresh.rank(DAY, inputs(bars, DAY, SYMBOLS)));
    }

    @Test
    void orderOfTheInputMapDoesNotMatter() {
        Map<String, List<DailyBar>> bars = bars();
        RandomRule rule = new RandomRule(7L);
        List<String> reversed = new ArrayList<>(SYMBOLS);
        java.util.Collections.reverse(reversed);
        assertEquals(rule.rank(DAY, inputs(bars, DAY, SYMBOLS)), rule.rank(DAY, inputs(bars, DAY, reversed)));
    }

    @Test
    void everySymbolWithABarOnTheDayIsACandidateOnce() {
        List<Candidate> candidates = new RandomRule(7L).rank(DAY, inputs(bars(), DAY, SYMBOLS));
        assertEquals(new java.util.TreeSet<>(SYMBOLS), new java.util.TreeSet<>(symbols(candidates)));
        assertEquals(SYMBOLS.size(), candidates.size());
        for (int i = 1; i < candidates.size(); i++) {
            Candidate prev = candidates.get(i - 1);
            Candidate next = candidates.get(i);
            int byScore = prev.score().compareTo(next.score());
            assertTrue(byScore > 0 || (byScore == 0 && prev.symbol().compareTo(next.symbol()) < 0),
                    "not best first: " + candidates);
        }
        for (Candidate c : candidates) {
            assertTrue(c.score().signum() >= 0 && c.score().compareTo(BigDecimal.ONE) < 0, c.toString());
        }
    }

    @Test
    void twoSeedsDiffer() {
        Map<String, List<DailyBar>> bars = bars();
        List<String> one = symbols(new RandomRule(1L).rank(DAY, inputs(bars, DAY, SYMBOLS)));
        List<String> two = symbols(new RandomRule(2L).rank(DAY, inputs(bars, DAY, SYMBOLS)));
        assertNotEquals(one, two);
    }

    @Test
    void twoDaysDiffer() {
        Map<String, List<DailyBar>> bars = bars();
        RandomRule rule = new RandomRule(7L);
        assertNotEquals(symbols(rule.rank(DAY, inputs(bars, DAY, SYMBOLS))),
                symbols(rule.rank(OTHER_DAY, inputs(bars, OTHER_DAY, SYMBOLS))));
    }

    @Test
    void symbolWithoutABarOnTheDayIsSkipped() {
        Map<String, List<DailyBar>> bars = bars();
        bars.get("CCC").removeIf(b -> b.date().equals(DAY));
        List<Candidate> candidates = new RandomRule(7L).rank(DAY, inputs(bars, DAY, SYMBOLS));
        assertEquals(SYMBOLS.size() - 1, candidates.size());
        assertTrue(!symbols(candidates).contains("CCC"), candidates.toString());
    }

    @Test
    void noInputsGiveAnEmptyList() {
        assertEquals(List.of(), new RandomRule(7L).rank(DAY, Map.of()));
    }

    @Test
    void seedIsNotAParameter() {
        RandomRule rule = new RandomRule(7L);
        assertEquals("R0", rule.id());
        assertEquals(Map.of(), rule.parameters());
        assertEquals(7L, rule.seed());
    }

    @Test
    void passesTheLookAheadCheck() {
        for (long seed = 1; seed <= 5; seed++) {
            LookAheadCheck.assertNoLookAhead(new RandomRule(seed), bars(), bars(), DAY, 42L);
        }
    }
}
