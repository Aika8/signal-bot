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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-008: R3, the screener's PASS rule as an entry rule (D-010 §4, §7). */
class ScreenPassRuleTest {

    private static final LocalDate START = LocalDate.of(2025, 1, 1);
    /** Day 70 of every series: more than {@code ScreenRule.BARS} bars of history up to it. */
    private static final LocalDate DAY = START.plusDays(69);
    private static final int AFTER = 10;
    private static final BigDecimal MAX_PRICE = new BigDecimal("500");

    /** A bar whose true range is exactly {@code range} around a flat close: ATR% = range / close × 100. */
    private static DailyBar bar(LocalDate date, String close, String range, long volume) {
        BigDecimal c = new BigDecimal(close);
        BigDecimal half = new BigDecimal(range).divide(BigDecimal.valueOf(2));
        return new DailyBar(date, c, c.add(half), c.subtract(half), c, volume);
    }

    /** 70 bars up to DAY and AFTER more, all alike; modifiable. */
    private static List<DailyBar> flat(String close, String range, long volume) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i < 70 + AFTER; i++) {
            bars.add(bar(START.plusDays(i), close, range, volume));
        }
        return bars;
    }

    private static Map<String, RuleInput> inputs(Map<String, List<DailyBar>> adjusted,
                                                 Map<String, List<DailyBar>> raw, LocalDate day) {
        Map<String, RuleInput> out = new TreeMap<>();
        for (String symbol : adjusted.keySet()) {
            out.put(symbol, new RuleInput(new PointInTimeBars(adjusted.get(symbol)).view(day),
                    new PointInTimeBars(raw.get(symbol)).view(day)));
        }
        return out;
    }

    private static Map<String, List<DailyBar>> copy(Map<String, List<DailyBar>> bars) {
        Map<String, List<DailyBar>> out = new TreeMap<>();
        bars.forEach((s, b) -> out.put(s, new ArrayList<>(b)));
        return out;
    }

    private static List<Candidate> rank(Map<String, List<DailyBar>> adjusted, Map<String, List<DailyBar>> raw) {
        return new ScreenPassRule(MAX_PRICE).rank(DAY, inputs(adjusted, raw, DAY));
    }

    private static List<String> symbols(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::symbol).toList();
    }

    /** Without a split the adjusted and the raw series are the same. */
    private static Map<String, List<DailyBar>> unsplit() {
        Map<String, List<DailyBar>> bars = new TreeMap<>();
        bars.put("AAA", flat("100", "2.5", 6_000_000));   // ATR% 2.50
        bars.put("BBB", flat("100", "3.1", 6_000_000));   // ATR% 3.10
        bars.put("CCC", flat("100", "3.8", 6_000_000));   // ATR% 3.80
        bars.put("DDD", flat("100", "2.9", 6_000_000));   // ATR% 2.90, as close to 3 as BBB
        bars.put("EEE", flat("100", "1.5", 6_000_000));   // ATR% 1.50: too calm
        bars.put("FFF", flat("100", "4.5", 6_000_000));   // ATR% 4.50: too wild
        bars.put("GGG", flat("100", "3.0", 4_990_000));   // ADV 4.99 M: too thin
        bars.put("HHH", flat("500.01", "15", 6_000_000)); // price above the max
        bars.put("III", flat("500", "15", 5_000_000));    // every bound exactly met: ATR% 3.00, ADV 5.00, price 500
        return bars;
    }

    @Test
    void passingSymbolsAreRankedByAtrPercentClosestToThree() {
        List<Candidate> candidates = rank(unsplit(), unsplit());

        assertEquals(List.of("III", "BBB", "DDD", "AAA", "CCC"), symbols(candidates));
        assertEquals(new BigDecimal("0.00"), candidates.get(0).score());
        assertEquals(new BigDecimal("-0.10"), candidates.get(1).score());
        assertEquals(new BigDecimal("-0.10"), candidates.get(2).score());
        assertEquals(new BigDecimal("-0.50"), candidates.get(3).score());
        assertEquals(new BigDecimal("-0.80"), candidates.get(4).score());
        assertEquals("ATR% 3.10, ADV 6.00 M, price 100", candidates.get(1).reason());
    }

    @Test
    void symbolsFailingThePassRuleAreNotCandidates() {
        List<String> candidates = symbols(rank(unsplit(), unsplit()));
        for (String failing : List.of("EEE", "FFF", "GGG", "HHH")) {
            assertTrue(!candidates.contains(failing), failing + " in " + candidates);
        }
    }

    /**
     * A 10:1 split after DAY: the adjusted series divides every earlier price by 10 and multiplies every earlier
     * volume by 10; the raw series keeps what was traded on and before DAY.
     */
    private static void splitTenForOneAfterDay(String symbol, String rawClose, String rawRange, long rawVolume,
                                               Map<String, List<DailyBar>> adjusted,
                                               Map<String, List<DailyBar>> raw) {
        BigDecimal ten = BigDecimal.TEN;
        String adjClose = new BigDecimal(rawClose).divide(ten).toPlainString();
        String adjRange = new BigDecimal(rawRange).divide(ten).toPlainString();
        List<DailyBar> adj = new ArrayList<>();
        List<DailyBar> rw = new ArrayList<>();
        for (int i = 0; i < 70 + AFTER; i++) {
            LocalDate date = START.plusDays(i);
            adj.add(bar(date, adjClose, adjRange, rawVolume * 10));
            rw.add(i < 70 ? bar(date, rawClose, rawRange, rawVolume) : bar(date, adjClose, adjRange, rawVolume * 10));
        }
        adjusted.put(symbol, adj);
        raw.put(symbol, rw);
    }

    @Test
    void aStockThatSplitsAfterTheDayIsJudgedOnItsRealPriceAndVolumeOfTheDay() {
        Map<String, List<DailyBar>> adjusted = new TreeMap<>();
        Map<String, List<DailyBar>> raw = new TreeMap<>();
        splitTenForOneAfterDay("PASS", "300", "9", 6_000_000, adjusted, raw);     // real: 300 USD, 6 M shares
        splitTenForOneAfterDay("DEAR", "600", "18", 6_000_000, adjusted, raw);    // real 600 > 500; adjusted 60
        splitTenForOneAfterDay("THIN", "300", "9", 1_000_000, adjusted, raw);     // real 1 M; adjusted 10 M

        List<Candidate> candidates = rank(adjusted, raw);

        assertEquals(List.of("PASS"), symbols(candidates));
        assertEquals("ATR% 3.00, ADV 6.00 M, price 300", candidates.get(0).reason());
        assertEquals(new BigDecimal("0.00"), candidates.get(0).score());
    }

    @Test
    void atrPercentComesFromTheAdjustedSeries() {
        // a 2:1 split ten bars before DAY: the raw series gaps from 200 to 100 (its ATR% would blow far past 4),
        // the adjusted one is flat at 100 with an ATR% of 3; the raw volume doubles at the split
        List<DailyBar> adj = new ArrayList<>();
        List<DailyBar> rw = new ArrayList<>();
        for (int i = 0; i < 70 + AFTER; i++) {
            LocalDate date = START.plusDays(i);
            adj.add(bar(date, "100", "3", 12_000_000));
            rw.add(i < 60 ? bar(date, "200", "6", 6_000_000) : bar(date, "100", "3", 12_000_000));
        }
        List<Candidate> candidates = rank(Map.of("SPLT", adj), Map.of("SPLT", rw));

        assertEquals(List.of("SPLT"), symbols(candidates));
        // ADV over the raw window: 50 bars of 6 M and 10 of 12 M
        assertEquals("ATR% 3.00, ADV 7.00 M, price 100", candidates.get(0).reason());
    }

    @Test
    void onlyTheLastScreenerBarsCount() {
        // 70 bars up to DAY: the first 10 traded nothing, the last 60 traded 5 M a day
        List<DailyBar> bars = flat("100", "3", 5_000_000);
        for (int i = 0; i < 10; i++) {
            bars.set(i, bar(START.plusDays(i), "100", "3", 0));
        }
        List<Candidate> candidates = rank(Map.of("WNDW", bars), Map.of("WNDW", bars));
        assertEquals(List.of("WNDW"), symbols(candidates));
        assertEquals("ATR% 3.00, ADV 5.00 M, price 100", candidates.get(0).reason());
    }

    @Test
    void aSymbolWithoutABarOnTheDayIsSkipped() {
        Map<String, List<DailyBar>> adjusted = unsplit();
        Map<String, List<DailyBar>> raw = unsplit();
        raw.get("BBB").removeIf(b -> b.date().equals(DAY));
        adjusted.get("III").removeIf(b -> b.date().equals(DAY));
        assertEquals(List.of("DDD", "AAA", "CCC"), symbols(rank(adjusted, raw)));
    }

    @Test
    void aSymbolWithTooShortAHistoryForAnAtrIsSkipped() {
        List<DailyBar> shortHistory = new ArrayList<>(flat("100", "3", 6_000_000).subList(70 - 14, 70));
        assertEquals(List.of(), rank(Map.of("NEW", shortHistory), Map.of("NEW", shortHistory)));

        List<DailyBar> justEnough = new ArrayList<>(flat("100", "3", 6_000_000).subList(70 - 15, 70));
        assertEquals(List.of("NEW"), symbols(rank(Map.of("NEW", justEnough), Map.of("NEW", justEnough))));
    }

    @Test
    void noInputsGiveAnEmptyList() {
        assertEquals(List.of(), new ScreenPassRule(MAX_PRICE).rank(DAY, Map.of()));
    }

    @Test
    void idAndParameters() {
        ScreenPassRule rule = new ScreenPassRule(new BigDecimal("150.50"));
        assertEquals("R3", rule.id());
        assertEquals(Map.of("maxPrice", "150.50"), rule.parameters());
    }

    @Test
    void maxPriceMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new ScreenPassRule(null));
        assertThrows(IllegalArgumentException.class, () -> new ScreenPassRule(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new ScreenPassRule(new BigDecimal("-1")));
    }

    @Test
    void passesTheLookAheadCheck() {
        Map<String, List<DailyBar>> adjusted = copy(unsplit());
        Map<String, List<DailyBar>> raw = copy(unsplit());
        splitTenForOneAfterDay("PASS", "300", "9", 6_000_000, adjusted, raw);
        splitTenForOneAfterDay("DEAR", "600", "18", 6_000_000, adjusted, raw);
        for (long seed = 1; seed <= 5; seed++) {
            LookAheadCheck.assertNoLookAhead(new ScreenPassRule(MAX_PRICE), adjusted, raw, DAY, seed);
        }
    }
}
