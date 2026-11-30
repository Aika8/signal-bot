package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.LookAheadCheck;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** BT-006: R2, close above the 100-session average after three lower closes, ranked by the pullback (D-010 §7). */
class PullbackRuleTest {

    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    /** With 100 bars from START (index 0…99) the last is on DAY: index 99 = D, 96 = D−3, 95…99 = the 5 sessions. */
    private static final LocalDate DAY = START.plusDays(99);

    private final PullbackRule rule = new PullbackRule();

    private static DailyBar bar(int index, String close) {
        return bar(index, close, close);
    }

    private static DailyBar bar(int index, String close, String high) {
        BigDecimal c = new BigDecimal(close);
        return new DailyBar(START.plusDays(index), c, new BigDecimal(high), c, c, 1_000_000);
    }

    /**
     * {@code count} bars from START: flat at {@code flat}, the last four (D−3…D, D = index count − 1) closing at
     * {@code tail}; modifiable.
     */
    private static List<DailyBar> series(int count, String flat, String... tail) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < count - tail.length; i++) {
            bars.add(bar(i, flat));
        }
        for (int i = 0; i < tail.length; i++) {
            bars.add(bar(count - tail.length + i, tail[i]));
        }
        return bars;
    }

    private static List<DailyBar> pullback(String... tail) {
        return series(100, "100", tail);
    }

    private List<Candidate> rank(LocalDate day, Map<String, List<DailyBar>> adjusted) {
        Map<String, RuleInput> inputs = new TreeMap<>();
        adjusted.forEach((symbol, bars) -> inputs.put(symbol, new RuleInput(
                new PointInTimeBars(bars).view(day), new PointInTimeBars(bars).view(day))));
        return rule.rank(day, inputs);
    }

    private List<Candidate> rankOne(List<DailyBar> adjusted) {
        return rank(DAY, Map.of("AAA", adjusted));
    }

    /** Compares the score rounded to 6 decimals, HALF_UP. */
    private static void assertScore(String expected, Candidate candidate) {
        assertEquals(new BigDecimal(expected), candidate.score().setScale(6, RoundingMode.HALF_UP),
                () -> "score of " + candidate.symbol() + " was " + candidate.score());
    }

    @Test
    void idAndParametersAreTheStartingValues() {
        assertEquals("R2", rule.id());
        assertEquals(Map.of("TREND_SESSIONS", "100", "DOWN_CLOSES", "3", "HIGH_SESSIONS", "5"), rule.parameters());
        assertEquals(100, PullbackRule.TREND_SESSIONS);
        assertEquals(3, PullbackRule.DOWN_CLOSES);
        assertEquals(5, PullbackRule.HIGH_SESSIONS);
    }

    @Test
    void threeLowerClosesAboveTheAverageIsACandidate() {
        // closes 115 > 112 > 110 > 108 on D−3…D; average (96 × 100 + 115 + 112 + 110 + 108) / 100 = 100.45 < 108
        // 5-session high max(100, 115, 112, 110, 108) = 115; distance (115 − 108) / 115 × 100 = 6.0869565…
        List<Candidate> candidates = rankOne(pullback("115", "112", "110", "108"));

        assertEquals(1, candidates.size());
        assertEquals("AAA", candidates.get(0).symbol());
        assertScore("6.086957", candidates.get(0));
    }

    @Test
    void twoLowerClosesIsNotACandidate() {
        // 110 < 112 on D−3 → D−2 is a rise: only D−1 and D are lower closes
        assertEquals(List.of(), rankOne(pullback("110", "112", "110", "108")));
    }

    @Test
    void anEqualCloseBreaksTheRun() {
        // D−2 equals D−3: not strictly lower
        assertEquals(List.of(), rankOne(pullback("112", "112", "110", "108")));
    }

    @Test
    void closeBelowTheAverageIsNotACandidate() {
        // flat 150, then 115 > 112 > 110 > 108: average (96 × 150 + 445) / 100 = 148.45 > 108
        assertEquals(List.of(), rankOne(series(100, "150", "115", "112", "110", "108")));
    }

    @Test
    void closeEqualToTheAverageIsNotACandidate() {
        // flat 99.9375, then 103 > 102 > 101 > 100: average (96 × 99.9375 + 406) / 100 = (9594 + 406) / 100 = 100
        assertEquals(List.of(), rankOne(series(100, "99.9375", "103", "102", "101", "100")));
    }

    @Test
    void theAverageTakesOnlyTheLast100Closes() {
        // 101 bars: index 0 closes 10000 and lies outside the window (index 1…100); the window is as in the first
        // test, average 100.45 < 108; with index 0 inside it the close would be below the average
        List<DailyBar> bars = series(101, "100", "115", "112", "110", "108");
        bars.set(0, bar(0, "10000"));

        List<Candidate> candidates = rank(START.plusDays(100), Map.of("AAA", bars));

        assertEquals(1, candidates.size());
        assertScore("6.086957", candidates.get(0));
    }

    @Test
    void theHighOfDCountsAndAHighOlderThan5SessionsDoesNot() {
        // D's high 130 is in the window D−4…D: distance (130 − 108) / 130 × 100 = 16.923076…
        List<DailyBar> withHighOnD = pullback("115", "112", "110", "108");
        withHighOnD.set(99, bar(99, "108", "130"));
        assertScore("16.923077", rankOne(withHighOnD).get(0));

        // index 94 (D−5) is outside the window: its high 200 is ignored, the high stays 115 → 6.0869565…
        List<DailyBar> withOldHigh = pullback("115", "112", "110", "108");
        withOldHigh.set(94, bar(94, "100", "200"));
        assertScore("6.086957", rankOne(withOldHigh).get(0));
    }

    @Test
    void aHighOnTheOldestOfThe5SessionsCounts() {
        // index 95 (D−4) is the oldest session of the window D−4…D: its high 130 is the 5-session high,
        // distance (130 − 108) / 130 × 100 = 16.923076…; a 4-session window (D−3…D) would give 115 → 6.0869565…
        List<DailyBar> withHighOnDMinus4 = pullback("115", "112", "110", "108");
        withHighOnDMinus4.set(95, bar(95, "100", "130"));

        List<Candidate> candidates = rankOne(withHighOnDMinus4);

        assertEquals(1, candidates.size());
        assertScore("16.923077", candidates.get(0));
    }

    @Test
    void rankedByTheDeeperPullbackFirstThenBySymbol() {
        // AAA, CCC: 6.0869565… (as above); BBB: 120 > 115 > 112 > 108, average 100.55, (120 − 108) / 120 × 100 = 10
        List<Candidate> candidates = rank(DAY, Map.of(
                "CCC", pullback("115", "112", "110", "108"),
                "AAA", pullback("115", "112", "110", "108"),
                "BBB", pullback("120", "115", "112", "108")));

        assertEquals(List.of("BBB", "AAA", "CCC"), candidates.stream().map(Candidate::symbol).toList());
        assertScore("10.000000", candidates.get(0));
        assertScore("6.086957", candidates.get(1));
    }

    @Test
    void fewerThan100SessionsIsNotACandidate() {
        // 99 bars, last on D: the 100-session average is not defined
        List<DailyBar> bars = series(99, "100", "115", "112", "110", "108");

        assertEquals(List.of(), rank(START.plusDays(98), Map.of("AAA", bars)));
    }

    @Test
    void noBarOnDIsNotACandidate() {
        // the last bar is the day before the decision day
        assertEquals(List.of(), rank(DAY.plusDays(1), Map.of("AAA", pullback("115", "112", "110", "108"))));
    }

    @Test
    void passesTheLookAheadCheck() {
        // 110 bars: D = index 99 as in the first test, ten bars after it for the check to replace
        Map<String, List<DailyBar>> adjusted = new TreeMap<>();
        Map<String, List<DailyBar>> raw = new TreeMap<>();
        for (String symbol : List.of("AAA", "BBB", "CCC")) {
            List<DailyBar> bars = pullback("115", "112", "110", "108");
            for (int i = 100; i < 110; i++) {
                bars.add(bar(i, "100"));
            }
            adjusted.put(symbol, bars);
            raw.put(symbol, new ArrayList<>(bars));
        }
        adjusted.put("CCC", series(110, "150", "115", "112", "110", "108")); // not a candidate on D
        raw.put("CCC", new ArrayList<>(adjusted.get("CCC")));

        for (long seed = 1; seed <= 5; seed++) {
            LookAheadCheck.assertNoLookAhead(rule, adjusted, raw, DAY, seed);
        }
    }
}
