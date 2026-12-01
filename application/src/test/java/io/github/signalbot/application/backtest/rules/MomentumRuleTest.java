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
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-005: R1, close above the 20-session high, ranked by the 60-session return (D-010 §7). */
class MomentumRuleTest {

    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    /** With 61 bars from START (index 0…60) the last is on DAY: index 60 = D, 59…40 = the 20 sessions before D. */
    private static final LocalDate DAY = START.plusDays(60);

    private final MomentumRule rule = new MomentumRule();

    private static DailyBar flat(int index, String price) {
        BigDecimal p = new BigDecimal(price);
        return new DailyBar(START.plusDays(index), p, p, p, p, 1_000_000);
    }

    /** {@code count} flat bars from START at {@code price}; modifiable. */
    private static List<DailyBar> series(int count, String price) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            bars.add(flat(i, price));
        }
        return bars;
    }

    /** Flat bars at {@code flat}, the first (D − 60) closing at {@code base}, D (index 60) closing at {@code close}. */
    private static List<DailyBar> breakout(String base, String flat, String close) {
        List<DailyBar> bars = series(61, flat);
        bars.set(0, flat(0, base));
        bars.set(60, flat(60, close));
        return bars;
    }

    private static void setHigh(List<DailyBar> bars, int index, String high) {
        DailyBar b = bars.get(index);
        bars.set(index, new DailyBar(b.date(), b.open(), new BigDecimal(high), b.low(), b.close(), b.volume()));
    }

    private List<Candidate> rank(LocalDate day, Map<String, List<DailyBar>> adjusted,
                                 Map<String, List<DailyBar>> raw) {
        Map<String, RuleInput> inputs = new TreeMap<>();
        adjusted.forEach((symbol, bars) -> inputs.put(symbol, new RuleInput(
                new PointInTimeBars(bars).view(day), new PointInTimeBars(raw.get(symbol)).view(day))));
        return rule.rank(day, inputs);
    }

    private List<Candidate> rankOne(List<DailyBar> adjusted) {
        return rank(DAY, Map.of("AAA", adjusted), Map.of("AAA", adjusted));
    }

    private static void assertScore(String expected, Candidate candidate) {
        assertEquals(0, new BigDecimal(expected).compareTo(candidate.score()),
                () -> "score of " + candidate.symbol() + " was " + candidate.score() + ", expected " + expected);
    }

    @Test
    void idAndParametersAreTheStartingValues() {
        assertEquals("R1", rule.id());
        assertEquals(Map.of("BREAKOUT_SESSIONS", "20", "RANK_SESSIONS", "60"), rule.parameters());
        assertEquals(20, MomentumRule.BREAKOUT_SESSIONS);
        assertEquals(60, MomentumRule.RANK_SESSIONS);
    }

    @Test
    void closeAboveTheHighestHighOfThe20SessionsBeforeIsACandidate() {
        // window high: 100 everywhere, 105 on index 50 → highest 105; close 106 > 105
        // return: 106 / 100 − 1 = 0.06
        List<DailyBar> bars = breakout("100", "100", "106");
        setHigh(bars, 50, "105");

        List<Candidate> candidates = rankOne(bars);

        assertEquals(1, candidates.size());
        assertEquals("AAA", candidates.get(0).symbol());
        assertScore("0.06", candidates.get(0));
    }

    @Test
    void closeEqualToTheHighestHighIsNotACandidate() {
        // highest high 105 on index 40 (the oldest of the 20 sessions); close 105 is not above it
        List<DailyBar> bars = breakout("100", "100", "105");
        setHigh(bars, 40, "105");

        assertEquals(List.of(), rankOne(bars));
    }

    @Test
    void closeBelowTheHighestHighIsNotACandidate() {
        // highest high 110 on index 59 (the session just before D); close 105 < 110
        List<DailyBar> bars = breakout("100", "100", "105");
        setHigh(bars, 59, "110");

        assertEquals(List.of(), rankOne(bars));
    }

    @Test
    void aHighOlderThan20SessionsDoesNotCount() {
        // index 39 is the 21st session before D: its high 200 is outside the window; window highest = 100 < 101
        // return: 101 / 100 − 1 = 0.01
        List<DailyBar> bars = breakout("100", "100", "101");
        setHigh(bars, 39, "200");

        List<Candidate> candidates = rankOne(bars);

        assertEquals(1, candidates.size());
        assertScore("0.01", candidates.get(0));
    }

    @Test
    void theHighOfDItselfDoesNotCount() {
        // D: close 110, high 120 — the close is compared with the 20 sessions before D only (highest 100)
        List<DailyBar> bars = breakout("100", "100", "110");
        setHigh(bars, 60, "120");

        assertEquals(1, rankOne(bars).size());
    }

    @Test
    void candidatesAreRankedByThe60SessionReturnBestFirst() {
        Map<String, List<DailyBar>> adjusted = new TreeMap<>();
        // AAA: 110 / 100 − 1 = 0.10
        adjusted.put("AAA", breakout("100", "100", "110"));
        // BBB: base 40 on D − 60, flat 50 in between: 60 / 40 − 1 = 0.50 (the base is D − 60, not D − 20)
        adjusted.put("BBB", breakout("40", "50", "60"));
        // CCC: 25 / 20 − 1 = 0.25
        adjusted.put("CCC", breakout("20", "20", "25"));
        // DDD: no breakout (close 20 = flat high 20), not ranked though its return 20 / 10 − 1 = 1.00 is the best
        adjusted.put("DDD", breakout("10", "20", "20"));

        List<Candidate> candidates = rank(DAY, adjusted, adjusted);

        assertEquals(List.of("BBB", "CCC", "AAA"), candidates.stream().map(Candidate::symbol).toList());
        assertScore("0.50", candidates.get(0));
        assertScore("0.25", candidates.get(1));
        assertScore("0.10", candidates.get(2));
    }

    @Test
    void equalReturnsAreOrderedBySymbol() {
        Map<String, List<DailyBar>> adjusted = new TreeMap<>();
        // both 0.20: 120 / 100 − 1 and 60 / 50 − 1
        adjusted.put("ZZZ", breakout("100", "100", "120"));
        adjusted.put("MMM", breakout("50", "50", "60"));

        List<Candidate> candidates = rank(DAY, adjusted, adjusted);

        assertEquals(List.of("MMM", "ZZZ"), candidates.stream().map(Candidate::symbol).toList());
    }

    @Test
    void fewerThan61SessionsIsNotACandidate() {
        // 60 bars: index 0…59, D = index 59; a breakout (close 110 over flat 100) but no close 60 sessions back
        List<DailyBar> bars = series(60, "100");
        bars.set(59, flat(59, "110"));
        LocalDate day = START.plusDays(59);

        assertEquals(List.of(), rank(day, Map.of("AAA", bars), Map.of("AAA", bars)));
    }

    @Test
    void exactly61SessionsIsEnough() {
        assertEquals(1, rankOne(breakout("100", "100", "110")).size());
    }

    @Test
    void noBarOnTheDayIsNotACandidate() {
        // bars up to D (index 60) exist, the rule is asked about D + 1, which has no bar
        List<DailyBar> bars = breakout("100", "100", "110");
        LocalDate next = DAY.plusDays(1);

        assertEquals(List.of(), rank(next, Map.of("AAA", bars), Map.of("AAA", bars)));
    }

    @Test
    void theAdjustedSeriesDecidesNotTheRaw() {
        // adjusted: breakout 110 over 100; raw: a 2-for-1 split later, so the raw level is twice, without breakout
        List<DailyBar> adjusted = breakout("100", "100", "110");
        List<DailyBar> raw = breakout("200", "200", "200");

        List<Candidate> candidates = rank(DAY, Map.of("AAA", adjusted), Map.of("AAA", raw));

        assertEquals(1, candidates.size());
        assertScore("0.10", candidates.get(0));
    }

    @Test
    void emptyInputsGiveNoCandidates() {
        assertEquals(List.of(), rule.rank(DAY, Map.of()));
    }

    @Test
    void decidesNothingFromBarsAfterTheDay() {
        Map<String, List<DailyBar>> adjusted = new TreeMap<>();
        Map<String, List<DailyBar>> raw = new TreeMap<>();
        for (String[] s : new String[][] {{"AAA", "100", "100", "110"}, {"BBB", "40", "50", "60"},
                {"CCC", "20", "20", "20"}}) {
            List<DailyBar> a = breakout(s[1], s[2], s[3]);
            List<DailyBar> r = breakout(s[1], s[2], s[3]);
            for (int i = 61; i < 71; i++) { // ten bars after D
                a.add(flat(i, "500"));
                r.add(flat(i, "500"));
            }
            adjusted.put(s[0], a);
            raw.put(s[0], r);
        }
        assertTrue(rank(DAY, adjusted, raw).size() == 2);

        LookAheadCheck.assertNoLookAhead(rule, adjusted, raw, DAY, 7L);
    }
}
