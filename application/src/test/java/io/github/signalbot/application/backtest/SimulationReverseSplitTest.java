package io.github.signalbot.application.backtest;

import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AUTO-20261216-1 (replaces AUTO-20261215-9): a position held through a reverse split that leaves less than half a
 * share is closed on the split day as cash in lieu.
 *
 * <p>One symbol RRR, adjusted flat at 10000 (high 10622.5, low 9377.5, so ATR 1245) on every day (the second test uses a narrower range). Before the split
 * day 27 the raw prices are the adjusted ones ÷ {@code ratio}; from day 27 on raw = adjusted. Decided on day 24,
 * entered on day 25 at 10010 adjusted (open + 10 bps), stop 10010 − 2 × 1245 = 7520, never touched.
 * With ratio 100: raw entry 100.10, raw stop 75.20, 24.90 a share; 1R budget 1000, round trip 2 × 0.40 →
 * floor(999.2 / 24.9) = 40 shares, buy fee 0.40, cost 4004. Fees: 0.01 USD per raw share. Worked out by hand.
 */
class SimulationReverseSplitTest {

    private static final LocalDate FIRST = LocalDate.of(2024, 1, 1);
    private static final int LAST = 30;
    private static final int SPLIT = 27;
    private static final FeeFunction CENT_PER_SHARE = (qty, notional) -> qty.multiply(new BigDecimal("0.01"));

    private static LocalDate day(int i) {
        return FIRST.plusDays(i);
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    /** Flat at 10000 with the given half-range: ATR = 2 × halfRange. */
    private static List<DailyBar> adjusted(String halfRange) {
        BigDecimal mid = d("10000");
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            bars.add(new DailyBar(day(i), mid, mid.add(d(halfRange)), mid.subtract(d(halfRange)), mid, 1_000_000));
        }
        return bars;
    }

    private static List<DailyBar> raw(List<DailyBar> adjusted, int ratio) {
        BigDecimal r = BigDecimal.valueOf(ratio);
        List<DailyBar> bars = new ArrayList<>();
        for (DailyBar a : adjusted) {
            if (a.date().isBefore(day(SPLIT))) {
                bars.add(new DailyBar(a.date(), a.open().divide(r), a.high().divide(r), a.low().divide(r),
                        a.close().divide(r), a.volume() * ratio));
            } else {
                bars.add(a);
            }
        }
        return bars;
    }

    private record OnceRule(LocalDate day) implements EntryRule {
        @Override
        public String id() {
            return "ONCE";
        }

        @Override
        public Map<String, String> parameters() {
            return Map.of();
        }

        @Override
        public List<Candidate> rank(LocalDate on, Map<String, RuleInput> inputs) {
            return on.equals(day) && inputs.containsKey("RRR")
                    ? List.of(new Candidate("RRR", BigDecimal.ONE, "scripted"))
                    : List.of();
        }
    }

    private static Simulation.Result run(String halfRange, int ratio) {
        ListedUniverse universe = new ListedUniverse(List.of(new ListedUniverse.Listing("RRR", day(0), null)));
        SimulationConfig config = new SimulationConfig(d("100000"), false, 10, CENT_PER_SHARE, RiskLimits.defaults());
        return new Simulation(config).run(new OnceRule(day(24)), universe, Map.of("RRR", adjusted(halfRange)),
                Map.of("RRR", raw(adjusted(halfRange), ratio)), day(24), day(LAST));
    }

    private static void assertSame(String expected, BigDecimal actual, String what) {
        assertEquals(0, d(expected).compareTo(actual), what + ": expected " + expected + ", was " + actual);
    }

    private static Simulation.Day dayOf(Simulation.Result result, int i) {
        return result.days().stream().filter(x -> x.day().equals(day(i))).findFirst().orElseThrow();
    }

    @Test
    void positionBelowHalfAShareAfterReverseSplitIsPaidOutAsCashInLieu() {
        Simulation.Result result = run("622.5", 100);

        assertEquals(1, result.trades().size());
        BacktestTrade trade = result.trades().get(0);
        assertEquals("RRR", trade.symbol());
        assertEquals(day(25), trade.entryDay());
        assertEquals(day(SPLIT), trade.exitDay(), "the first day the shares round to 0");
        assertTrue(trade.cashInLieu());
        assertNull(trade.exitType(), "no guard exit");
        assertEquals(40, trade.sharesAtEntry());
        assertEquals(0, trade.sharesAtExit());
        assertSame("100.10", trade.rawEntry(), "raw entry");
        assertSame("10000", trade.rawExit(), "the split day's raw close");
        assertSame("10000", trade.exit(), "the split day's adjusted close");
        assertSame("0.40", trade.fees(), "the buy fee only: no sell fee");
        assertSame("996", trade.oneR(), "40 × 24.90");
        // proceeds 10000 × 0.4 = 4000; realised 4000 − 4004 = −4; net −4 − 0 − 0.40 × 0.4 / 0.4
        assertSame("-4.40", trade.netResult(), "net result");
        assertSame("-0.0044", trade.r(), "R");
        assertTrue(result.openAtEnd().isEmpty());

        // cash before the split: 100000 − 4004 − 0.40; on the split day the proceeds 4000 are added
        Simulation.Day before = dayOf(result, SPLIT - 1);
        assertSame("95995.60", before.cash(), "cash while held");
        assertSame("4000", before.positionsValue(), "40 × raw close 100");
        Simulation.Day split = dayOf(result, SPLIT);
        assertSame("99995.60", split.cash(), "cash includes the proceeds");
        assertSame("0", split.positionsValue(), "nothing held");
        assertSame("99995.60", split.equity(), "equity includes the proceeds");
        assertSame("99995.60", result.days().get(result.days().size() - 1).equity(), "equity stays");
    }

    /**
     * The split-day bars of {@link #positionBelowHalfAShareAfterReverseSplitIsPaidOutAsCashInLieu} with the raw close
     * set apart from the raw open and from the adjusted close: from day 27 on, raw opens 12000 and closes 12500
     * (scale 1.25, as from a later adjustment) while the adjusted bar opens 9900 and closes 10000. Days before 27
     * are unchanged, so entry, stop and size are the same 40 shares at raw 100.10.
     */
    private static Simulation.Result runWithDistinctSplitDayPrices() {
        List<DailyBar> adjusted = new ArrayList<>();
        for (DailyBar a : adjusted("622.5")) {
            adjusted.add(a.date().isBefore(day(SPLIT)) ? a
                    : new DailyBar(a.date(), d("9900"), a.high(), a.low(), a.close(), a.volume()));
        }
        List<DailyBar> raw = new ArrayList<>();
        for (DailyBar r : raw(adjusted("622.5"), 100)) {
            raw.add(r.date().isBefore(day(SPLIT)) ? r
                    : new DailyBar(r.date(), d("12000"), d("13500"), d("11500"), d("12500"), r.volume()));
        }
        ListedUniverse universe = new ListedUniverse(List.of(new ListedUniverse.Listing("RRR", day(0), null)));
        SimulationConfig config = new SimulationConfig(d("100000"), false, 10, CENT_PER_SHARE, RiskLimits.defaults());
        return new Simulation(config).run(new OnceRule(day(24)), universe, Map.of("RRR", adjusted),
                Map.of("RRR", raw), day(24), day(LAST));
    }

    @Test
    void cashInLieuUsesTheSplitDaysRawCloseNotTheAdjustedCloseOrTheOpen() {
        Simulation.Result result = runWithDistinctSplitDayPrices();

        assertEquals(1, result.trades().size());
        BacktestTrade trade = result.trades().get(0);
        assertEquals(day(SPLIT), trade.exitDay());
        assertTrue(trade.cashInLieu());
        assertEquals(40, trade.sharesAtEntry());
        assertEquals(0, trade.sharesAtExit());
        assertSame("12500", trade.rawExit(), "the split day's raw close, not the raw open 12000");
        assertSame("10000", trade.exit(), "the split day's adjusted close, not the adjusted open 9900");
        assertSame("0.40", trade.fees(), "the buy fee only");
        // exact shares 40 × 100 × 10000 ÷ (10000 × 12500) = 0.32; proceeds 12500 × 0.32 = 4000
        // (adjusted close 10000 × 0.32 would give 3200, the raw open 12000 × 0.32 would give 3840)
        // realised 4000 − 4004 = −4; net −4 − 0.40 = −4.40; R −4.40 / 996
        assertSame("-4.40", trade.netResult(), "net result");
        assertSame("-0.0044", trade.r(), "R");

        Simulation.Day split = dayOf(result, SPLIT);
        assertSame("99995.60", split.cash(), "95995.60 + proceeds 4000");
        assertSame("0", split.positionsValue(), "nothing held");
        assertSame("99995.60", split.equity(), "equity includes the proceeds");
    }

    @Test
    void reverseSplitLeavingAtLeastOneShareKeepsThePosition() {
        // ATR 124.5, ratio 10: raw entry 1001, raw stop 752; 1R allows 40 shares, the 30 % cap
        // floor(30000 / 1001) = 29; 1-for-10 leaves 2.9 → 3 shares (BT-034 rounding), not 0
        Simulation.Result result = run("62.25", 10);

        assertTrue(result.trades().isEmpty(), "no trade: nothing rounds to 0");
        assertEquals(List.of("RRR"), result.openAtEnd());
        Simulation.Day before = dayOf(result, SPLIT - 1);
        Simulation.Day split = dayOf(result, SPLIT);
        assertSame("29000", before.positionsValue(), "29 × raw close 1000");
        assertSame("30000", split.positionsValue(), "3 × raw close 10000");
        assertEquals(0, before.cash().compareTo(split.cash()), "no cash in lieu");
        assertSame("70970.71", split.cash(), "100000 − 29 × 1001 − 0.29");
    }
}
