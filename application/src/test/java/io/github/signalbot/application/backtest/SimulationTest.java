package io.github.signalbot.application.backtest;

import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BT-011: entries, sizing and stop exits on a hand-made 3-symbol series.
 *
 * <ul>
 *   <li>AAA: flat at 50 (high 51, low 49), then a gap to 45 on day 33 (below its stop).</li>
 *   <li>BBB: a 2-for-1 split on day 27 while held (raw 80 before, 40 after; adjusted 40 throughout), then a drop
 *       through its stop inside the bar on day 30.</li>
 *   <li>CCC: at 6 with a 5-wide range: ATR 5, so {@code entry − 2 × ATR} is below zero and there is no usable
 *       stop.</li>
 * </ul>
 * Fees: 0.01 USD per raw share, so a split doubles the sell fee. Every number below is worked out by hand.
 */
class SimulationTest {

    private static final LocalDate FIRST = LocalDate.of(2024, 1, 1);
    private static final int LAST = 35;
    private static final FeeFunction CENT_PER_SHARE = (qty, notional) -> qty.multiply(new BigDecimal("0.01"));

    private static LocalDate day(int i) {
        return FIRST.plusDays(i);
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static DailyBar bar(int i, String open, String high, String low, String close, long volume) {
        return new DailyBar(day(i), d(open), d(high), d(low), d(close), volume);
    }

    private static List<DailyBar> aaa() {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            if (i < 33) {
                bars.add(bar(i, "50", "51", "49", "50", 1_000_000));
            } else {
                bars.add(bar(i, "45", "46", "44", "45", 1_000_000));
            }
        }
        return bars;
    }

    private static List<DailyBar> bbbAdjusted() {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            if (i < 30) {
                bars.add(bar(i, "40", "41", "39", "40", 1_000_000));
            } else if (i == 30) {
                bars.add(bar(i, "37", "38", "35", "36", 1_000_000));
            } else {
                bars.add(bar(i, "36", "37", "35", "36", 1_000_000));
            }
        }
        return bars;
    }

    /** Before the split on day 27 the raw prices are twice the adjusted ones and the volume half. */
    private static List<DailyBar> bbbRaw() {
        List<DailyBar> bars = new ArrayList<>();
        for (DailyBar a : bbbAdjusted()) {
            if (a.date().isBefore(day(27))) {
                BigDecimal two = BigDecimal.TWO;
                bars.add(new DailyBar(a.date(), a.open().multiply(two), a.high().multiply(two),
                        a.low().multiply(two), a.close().multiply(two), a.volume() / 2));
            } else {
                bars.add(a);
            }
        }
        return bars;
    }

    private static List<DailyBar> ccc() {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            bars.add(bar(i, "6", "10", "5", "6", 5_000_000));
        }
        return bars;
    }

    /** Ranks the scripted symbols of a day in the given order; nothing on other days. */
    private record ScriptedRule(Map<LocalDate, List<String>> script) implements EntryRule {
        @Override
        public String id() {
            return "SCRIPT";
        }

        @Override
        public Map<String, String> parameters() {
            return Map.of();
        }

        @Override
        public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
            List<String> order = script.getOrDefault(day, List.of());
            List<Candidate> ranked = new ArrayList<>();
            for (int i = 0; i < order.size(); i++) {
                if (inputs.containsKey(order.get(i))) {
                    ranked.add(new Candidate(order.get(i), BigDecimal.valueOf(order.size() - i), "scripted"));
                }
            }
            return ranked;
        }
    }

    private static SimulationConfig config() {
        return new SimulationConfig(d("100000"), false, 10, CENT_PER_SHARE, RiskLimits.defaults());
    }

    private static Simulation.Result run() {
        ListedUniverse universe = new ListedUniverse(List.of(
                new ListedUniverse.Listing("AAA", day(0), null),
                new ListedUniverse.Listing("BBB", day(0), null),
                new ListedUniverse.Listing("CCC", day(0), null)));
        Map<String, List<DailyBar>> adjusted = Map.of("AAA", aaa(), "BBB", bbbAdjusted(), "CCC", ccc());
        Map<String, List<DailyBar>> raw = Map.of("AAA", aaa(), "BBB", bbbRaw(), "CCC", ccc());
        ScriptedRule rule = new ScriptedRule(Map.of(
                day(24), List.of("BBB", "CCC"),   // BBB enters on day 25; CCC is second and does not
                day(26), List.of("BBB", "AAA"),   // BBB is held, so AAA enters on day 27
                day(28), List.of("CCC")));        // no usable stop on day 29: skipped and counted
        return new Simulation(config()).run(rule, universe, adjusted, raw, day(24), day(LAST));
    }

    private static void assertSame(String expected, BigDecimal actual, String what) {
        assertEquals(0, d(expected).compareTo(actual), what + ": expected " + expected + ", was " + actual);
    }

    @Test
    void splitHeldPositionIsSizedOnRawPricesAndStoppedInAdjustedPrices() {
        Simulation.Result result = run();

        BacktestTrade bbb = result.trades().get(0);
        assertEquals("BBB", bbb.symbol());
        assertEquals(day(24), bbb.decisionDay());
        assertEquals(day(25), bbb.entryDay());
        // no false stop on the split day 27 (raw 40 < raw stop 72.08): the stop fires on day 30 in adjusted prices
        assertEquals(day(30), bbb.exitDay());
        assertEquals(ExitType.EXIT_STOP, bbb.exitType());
        assertSame("40.04", bbb.entry(), "entry: open 40 + 10 bps");
        assertSame("36.04", bbb.stop(), "stop: entry − 2 × ATR 2");
        assertSame("80.08", bbb.rawEntry(), "raw entry: × scale 2 of day 25");
        assertSame("72.08", bbb.rawStop(), "raw stop");
        // 1R budget 1000, 8 a share: 125 before fees, 2 × 1.25 fees → floor(997.5 / 8) = 124
        assertEquals(124, bbb.sharesAtEntry());
        assertEquals(248, bbb.sharesAtExit(), "2-for-1 split while held");
        assertSame("36.00396", bbb.exit(), "stop level 36.04 − 10 bps");
        assertSame("36.00396", bbb.rawExit(), "scale 1 after the split");
        assertSame("3.72", bbb.fees(), "1.24 on 124 raw shares + 2.48 on 248");
        assertSame("992", bbb.oneR(), "124 × 8");
        // 248 × 36.00396 − 124 × 80.08 − 3.72
        assertSame("-1004.65792", bbb.netResult(), "net result");
        assertSame("-1.0128", bbb.r(), "R");
    }

    @Test
    void heldTopCandidateGivesWayAndGapFillsAtTheOpen() {
        Simulation.Result result = run();

        assertEquals(2, result.trades().size());
        BacktestTrade aaa = result.trades().get(1);
        assertEquals("AAA", aaa.symbol());
        assertEquals(day(26), aaa.decisionDay());
        assertEquals(day(27), aaa.entryDay());
        assertEquals(day(33), aaa.exitDay());
        assertEquals(ExitType.EXIT_STOP, aaa.exitType());
        assertSame("50.05", aaa.entry(), "entry");
        assertSame("46.05", aaa.stop(), "stop");
        // equity at the close of day 26: 90068.84 cash + 124 × 80 = 99988.84 → floor((999.8884 − 4.98) / 4) = 248
        assertEquals(248, aaa.sharesAtEntry());
        assertEquals(248, aaa.sharesAtExit());
        assertSame("44.955", aaa.exit(), "gap: the open 45 − 10 bps, not the stop");
        assertSame("4.96", aaa.fees(), "fees");
        assertSame("-1268.52", aaa.netResult(), "248 × 44.955 − 248 × 50.05 − 4.96");
        assertSame("-1.2788", aaa.r(), "R");
    }

    @Test
    void candidateWithoutUsableStopIsSkippedAndCounted() {
        Simulation.Result result = run();

        assertEquals(1, result.skippedNoStop());
        assertEquals(0, result.skippedSize());
        assertEquals(0, result.skippedNoBar());
        assertTrue(result.trades().stream().noneMatch(t -> t.symbol().equals("CCC")));
        assertTrue(result.openAtEnd().isEmpty());
    }

    @Test
    void equityAndCashAddUpAfterEveryDay() {
        Simulation.Result result = run();

        assertEquals(LAST - 24 + 1, result.days().size());
        for (Simulation.Day day : result.days()) {
            assertEquals(0, day.cash().add(day.positionsValue()).compareTo(day.equity()), day.day().toString());
        }
        Map<LocalDate, Simulation.Day> byDay = new java.util.HashMap<>();
        result.days().forEach(day -> byDay.put(day.day(), day));
        assertSame("100000", byDay.get(day(24)).equity(), "nothing held yet");
        assertSame("99988.84", byDay.get(day(26)).equity(), "90068.84 + 124 × 80");
        // the split does not move equity: 248 × 40 = 124 × 80
        assertSame("77653.96", byDay.get(day(27)).cash(), "after buying AAA");
        assertSame("99973.96", byDay.get(day(27)).equity(), "77653.96 + 248 × 40 + 248 × 50");
        assertSame("98980.46208", byDay.get(day(30)).equity(), "after BBB's stop, AAA at 50");
        Simulation.Day last = result.days().get(result.days().size() - 1);
        BigDecimal netSum = result.trades().stream().map(BacktestTrade::netResult)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertSame("97726.82208", last.cash(), "start + Σ net results");
        assertEquals(0, d("100000").add(netSum).compareTo(last.equity()));
        assertSame("0", last.positionsValue(), "nothing held at the end");
    }

    @Test
    void trailingOnChangesNothingWhenNoPriceReachesTheActivation() {
        ListedUniverse universe = new ListedUniverse(List.of(new ListedUniverse.Listing("AAA", day(0), null)));
        ScriptedRule rule = new ScriptedRule(Map.of(day(26), List.of("AAA")));
        SimulationConfig trailing = new SimulationConfig(d("100000"), true, 10, CENT_PER_SHARE,
                RiskLimits.defaults());

        Simulation.Result on = new Simulation(trailing).run(rule, universe, Map.of("AAA", aaa()),
                Map.of("AAA", aaa()), day(24), day(LAST));
        Simulation.Result off = new Simulation(config()).run(rule, universe, Map.of("AAA", aaa()),
                Map.of("AAA", aaa()), day(24), day(LAST));

        assertEquals(off.trades(), on.trades());
        assertEquals(ExitType.EXIT_STOP, on.trades().get(0).exitType());
    }

    /** Flat at {@code price} with a range of 1 % of it (ATR = price / 100), {@code volume} a day. */
    private static List<DailyBar> flat(String price, long volume) {
        BigDecimal p = d(price);
        BigDecimal half = p.multiply(d("0.005"));
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            bars.add(new DailyBar(day(i), p, p.add(half), p.subtract(half), p, volume));
        }
        return bars;
    }

    /**
     * Fix round 1 of BT-011: P, Q and R (flat at 50, ATR 0.5) enter capped at 30 %, so S (flat at 5, ATR 0.05) is
     * limited by the cash left. Before the fix S bought floor(10092.24 / 5.005) = 2016 shares for 10090.08 plus a
     * 20.16 fee, and the cash went to −18.00.
     */
    @Test
    void cashLimitedBuyLeavesRoomForItsFee() {
        ListedUniverse universe = new ListedUniverse(List.of(
                new ListedUniverse.Listing("P", day(0), null),
                new ListedUniverse.Listing("Q", day(0), null),
                new ListedUniverse.Listing("R", day(0), null),
                new ListedUniverse.Listing("S", day(0), null)));
        Map<String, List<DailyBar>> bars = Map.of("P", flat("50", 1_000_000), "Q", flat("50", 1_000_000),
                "R", flat("50", 1_000_000), "S", flat("5", 10_000_000));
        ScriptedRule rule = new ScriptedRule(Map.of(
                day(24), List.of("P"), day(25), List.of("Q"), day(26), List.of("R"), day(27), List.of("S")));

        Simulation.Result result = new Simulation(config()).run(rule, universe, bars, bars, day(24), day(LAST));

        assertTrue(result.trades().isEmpty(), "no stop is reached");
        assertEquals(List.of("P", "Q", "R", "S"), result.openAtEnd());
        assertEquals(0, result.skippedSize());
        for (Simulation.Day day : result.days()) {
            assertTrue(day.cash().signum() >= 0, day.day() + ": cash " + day.cash());
        }
        Map<LocalDate, Simulation.Day> byDay = new java.util.HashMap<>();
        result.days().forEach(day -> byDay.put(day.day(), day));
        // entry 50.05, stop 49.05: risk allows 1000 shares, the 30 % cap floor(30000 / 50.05) = 599
        // 599 × 50.05 = 29979.95 + fee 5.99 → cash 70014.06; equity 70014.06 + 599 × 50 = 99964.06
        assertSame("70014.06", byDay.get(day(25)).cash(), "after P");
        // cap floor(29989.218 / 50.05) = 599 again → cash 40028.12; equity 40028.12 + 1198 × 50 = 99928.12
        assertSame("40028.12", byDay.get(day(26)).cash(), "after Q");
        // cap floor(29978.436 / 50.05) = 598: 29929.90 + fee 5.98 → cash 10092.24; equity 99892.24
        assertSame("10092.24", byDay.get(day(27)).cash(), "after R");
        // S: entry 5.005, stop 4.905. Risk 998.9224 / 0.1 → 9989, cap floor(29967.672 / 5.005) = 5987.
        // Cash: the most it buys is floor(10092.24 / 5.005) = 2016, fee 20.16 → floor(10072.08 / 5.005) = 2012.
        // 2012 × 5.005 = 10070.06 + fee 20.12 = 10090.18 → cash 2.06
        assertSame("2.06", byDay.get(day(28)).cash(), "after S, limited by cash");
        assertSame("99862.06", byDay.get(day(28)).equity(), "2.06 + 1796 × 50 + 2012 × 5");
        assertSame("2.06", result.days().get(result.days().size() - 1).cash(), "nothing traded after S");
    }

    @Test
    void configRefusesSlippageTheExitsDoNotUse() {
        assertThrows(IllegalArgumentException.class,
                () -> new SimulationConfig(d("100000"), false, 5, CENT_PER_SHARE, RiskLimits.defaults()));
        assertThrows(IllegalArgumentException.class,
                () -> new SimulationConfig(BigDecimal.ZERO, false, 10, CENT_PER_SHARE, RiskLimits.defaults()));
    }
}
