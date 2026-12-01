package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-033: top N of a rule on a day, liquidity first (D-010 §2, §5). */
class RankingTest {

    private static final LocalDate FIRST = LocalDate.of(2026, 1, 5);
    /** Day D: 20 sessions before it, then D itself, then 5 sessions after it. */
    private static final LocalDate D = FIRST.plusDays(20);

    private static DailyBar bar(LocalDate date, BigDecimal close, long volume) {
        return new DailyBar(date, close, close, close, close, volume);
    }

    /** 26 bars at {@code close} × {@code volume}; the bars after D are at 1000 to catch a look past D. */
    private static PointInTimeBars series(String close, long volume) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= 25; i++) {
            LocalDate date = FIRST.plusDays(i);
            bars.add(bar(date, date.isAfter(D) ? new BigDecimal("1000") : new BigDecimal(close), volume));
        }
        return new PointInTimeBars(bars);
    }

    /** Liquid: 10 USD × 3 M shares = 30 M a session. */
    private static PointInTimeBars liquid(String close) {
        return series(close, 3_000_000);
    }

    /** Illiquid: 10 USD × 1 M shares = 10 M a session. */
    private static PointInTimeBars illiquid() {
        return series("10", 1_000_000);
    }

    /** Scores each symbol by its adjusted close of D and records what it was given. */
    private static final class SpyRule implements EntryRule {
        final List<Map<String, RuleInput>> calls = new ArrayList<>();

        @Override
        public String id() {
            return "SPY-RULE";
        }

        @Override
        public Map<String, String> parameters() {
            return Map.of();
        }

        @Override
        public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
            calls.add(inputs);
            List<Candidate> out = new ArrayList<>();
            inputs.forEach((symbol, input) -> {
                BigDecimal last = input.adjusted().on(day).close();
                out.add(new Candidate(symbol, last, "close " + last));
            });
            out.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
            return out;
        }
    }

    @Test
    void aSymbolFailingLiquidityNeverReachesTheRule() {
        SpyRule rule = new SpyRule();
        Map<String, PointInTimeBars> raw = Map.of("AAA", liquid("10"), "BBB", illiquid(), "CCC", liquid("4"));
        List<Candidate> top = Ranking.top(rule, List.of("AAA", "BBB", "CCC"), raw, raw, D, 5);

        assertEquals(1, rule.calls.size());
        assertEquals(Set.of("AAA"), rule.calls.get(0).keySet()); // BBB: ADV 10 M; CCC: raw close 4 < 5
        assertEquals(List.of("AAA"), top.stream().map(Candidate::symbol).toList());
    }

    @Test
    void returnsAtMostNInTheRulesOrder() {
        SpyRule rule = new SpyRule();
        Map<String, PointInTimeBars> raw = Map.of(
                "AAA", liquid("10"), "BBB", liquid("30"), "CCC", liquid("20"), "DDD", liquid("40"));
        List<Candidate> top = Ranking.top(rule, List.of("AAA", "BBB", "CCC", "DDD"), raw, raw, D, 2);

        assertEquals(List.of("DDD", "BBB"), top.stream().map(Candidate::symbol).toList());
        assertEquals(4, rule.calls.get(0).size());
    }

    @Test
    void fewerCandidatesThanNAreAllReturned() {
        Map<String, PointInTimeBars> raw = Map.of("AAA", liquid("10"), "BBB", liquid("20"));
        assertEquals(2, Ranking.top(new SpyRule(), List.of("AAA", "BBB"), raw, raw, D, 10).size());
    }

    @Test
    void theRuleSeesTheAdjustedAndRawViewsAsOfD() {
        SpyRule rule = new SpyRule();
        // a later 2-for-1 split halves the adjusted history: raw 10, adjusted 5
        Map<String, PointInTimeBars> raw = Map.of("AAA", liquid("10"));
        Map<String, PointInTimeBars> adjusted = Map.of("AAA", series("5", 6_000_000));
        List<Candidate> top = Ranking.top(rule, List.of("AAA"), adjusted, raw, D, 1);

        RuleInput input = rule.calls.get(0).get("AAA");
        assertEquals(D, input.adjusted().asOf());
        assertEquals(D, input.raw().asOf());
        assertEquals(D, input.adjusted().bars().get(input.adjusted().bars().size() - 1).date());
        assertEquals(0, new BigDecimal("5").compareTo(top.get(0).score()));
        assertEquals(0, new BigDecimal("10").compareTo(input.raw().on(D).close()));
    }

    @Test
    void onlyMembersOfTheDayAreRanked() {
        SpyRule rule = new SpyRule();
        Map<String, PointInTimeBars> raw = Map.of("AAA", liquid("10"), "BBB", liquid("20"));
        Ranking.top(rule, List.of("AAA"), raw, raw, D, 5);
        assertEquals(Set.of("AAA"), rule.calls.get(0).keySet());
    }

    @Test
    void aMemberWithoutARawSeriesIsSkipped() {
        SpyRule rule = new SpyRule();
        Map<String, PointInTimeBars> raw = Map.of("AAA", liquid("10"));
        Map<String, PointInTimeBars> adjusted = Map.of("AAA", liquid("10"), "BBB", liquid("20"));
        Ranking.top(rule, List.of("AAA", "BBB"), adjusted, raw, D, 5);
        assertEquals(Set.of("AAA"), rule.calls.get(0).keySet());
    }

    @Test
    void noMemberPassingGivesNothingAndTheRuleIsNotCalled() {
        SpyRule rule = new SpyRule();
        Map<String, PointInTimeBars> raw = Map.of("BBB", illiquid());
        assertTrue(Ranking.top(rule, List.of("BBB"), raw, raw, D, 5).isEmpty());
        assertTrue(rule.calls.isEmpty());
    }

    @Test
    void nOfZeroOrLessIsRefused() {
        Map<String, PointInTimeBars> raw = Map.of("AAA", liquid("10"));
        assertThrows(IllegalArgumentException.class,
                () -> Ranking.top(new SpyRule(), List.of("AAA"), raw, raw, D, 0));
        assertThrows(IllegalArgumentException.class,
                () -> Ranking.top(new SpyRule(), List.of("AAA"), raw, raw, D, -1));
    }

    @Test
    void aLiquidMemberWithoutAnAdjustedSeriesIsAnError() {
        Map<String, PointInTimeBars> raw = Map.of("AAA", liquid("10"));
        assertThrows(IllegalArgumentException.class,
                () -> Ranking.top(new SpyRule(), List.of("AAA"), Map.of(), raw, D, 5));
    }

    @Test
    void aRuleReturningASymbolItWasNotGivenIsRefused() {
        EntryRule cheat = new EntryRule() {
            @Override
            public String id() {
                return "CHEAT";
            }

            @Override
            public Map<String, String> parameters() {
                return Map.of();
            }

            @Override
            public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
                return List.of(new Candidate("BBB", BigDecimal.ONE, "not given"));
            }
        };
        Map<String, PointInTimeBars> raw = new HashMap<>(Map.of("AAA", liquid("10"), "BBB", illiquid()));
        assertThrows(IllegalStateException.class,
                () -> Ranking.top(cheat, List.of("AAA", "BBB"), raw, raw, D, 5));
    }
}
