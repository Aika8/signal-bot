package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D-012 in the day loop: ended series, stop-limit exits, the monthly cost.
 *
 * <p>Raw = adjusted. AAA and the calendar symbol CAL are flat at 100 (high 102, low 98, so ATR 4) from 2024-01-01.
 * AAA is decided on day 24 and entered on day 25 at 100.10, stop 100.10 − 2 × 4 = 92.10, 8 a share. Equity 100 000,
 * 1R budget 1000, round trip 2 × 1 → floor(998 / 8) = 124 shares, cost 12 412.40, buy fee 1. Worked out by hand.
 */
class SimulationBrokerTest {

    private static final LocalDate FIRST = LocalDate.of(2024, 1, 1);
    private static final int LAST = 50;
    private static final FeeFunction DOLLAR_PER_ORDER = (qty, notional) -> BigDecimal.ONE;

    private static LocalDate day(int i) {
        return FIRST.plusDays(i);
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static DailyBar flat(int i) {
        return new DailyBar(day(i), d("100"), d("102"), d("98"), d("100"), 1_000_000);
    }

    private static DailyBar bar(int i, String open, String high, String low, String close) {
        return new DailyBar(day(i), d(open), d(high), d(low), d(close), 1_000_000);
    }

    /** Flat bars of days 0…LAST; {@code changed} replaces the bar of its day, a null value removes it. */
    private static List<DailyBar> series(Map<Integer, DailyBar> changed) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            DailyBar bar = changed.containsKey(i) ? changed.get(i) : flat(i);
            if (bar != null) {
                bars.add(bar);
            }
        }
        return bars;
    }

    private static Map<Integer, DailyBar> without(int from, int to) {
        Map<Integer, DailyBar> removed = new TreeMap<>();
        for (int i = from; i <= to; i++) {
            removed.put(i, null);
        }
        return removed;
    }

    private record OnDays(Set<LocalDate> days) implements EntryRule {
        @Override
        public String id() {
            return "ON-DAYS";
        }

        @Override
        public Map<String, String> parameters() {
            return Map.of();
        }

        @Override
        public List<Candidate> rank(LocalDate on, Map<String, RuleInput> inputs) {
            return days.contains(on) && inputs.containsKey("AAA")
                    ? List.of(new Candidate("AAA", BigDecimal.ONE, "scripted"))
                    : List.of();
        }
    }

    private static SimulationConfig.Builder config(String equity) {
        return SimulationConfig.builder(d(equity), DOLLAR_PER_ORDER).trailing(false);
    }

    private static Simulation.Result run(Map<Integer, DailyBar> changed, SimulationConfig config) {
        return run(changed, config, LiquidityFilter::passes, Set.of(day(24)));
    }

    private static Simulation.Result run(Map<Integer, DailyBar> changed, SimulationConfig config,
                                         Predicate<PointInTimeBars.BarView> liquidity, Set<LocalDate> decisions) {
        Map<String, List<DailyBar>> bars = Map.of("AAA", series(changed), "CAL", series(Map.of()));
        ListedUniverse universe = new ListedUniverse(List.of(new ListedUniverse.Listing("AAA", day(0), null)));
        return new Simulation(config, liquidity).run(new OnDays(decisions), universe, bars, bars, day(24), day(LAST));
    }

    private static void assertSame(String expected, BigDecimal actual, String what) {
        assertEquals(0, d(expected).compareTo(actual), what + ": expected " + expected + ", was " + actual);
    }

    private static BigDecimal cashOn(Simulation.Result result, int i) {
        return result.days().stream().filter(x -> x.day().equals(day(i))).findFirst().orElseThrow().cash();
    }

    @Test
    void positionOfAnEndedSeriesIsPaidOutAtItsLastClose() {
        Map<Integer, DailyBar> changed = without(28, LAST);
        changed.put(27, bar(27, "100", "102", "96", "97"));

        Simulation.Result result = run(changed, config("100000").build());

        assertEquals(1, result.trades().size());
        BacktestTrade trade = result.trades().get(0);
        assertEquals(day(47), trade.exitDay(), "the 20th trading day without a bar: days 28 to 47");
        assertTrue(trade.cashInLieu());
        assertNull(trade.exitType());
        assertEquals(124, trade.sharesAtExit());
        assertSame("97", trade.rawExit(), "the last close");
        assertSame("1", trade.fees(), "the buy fee only");
        assertSame("-385.40", trade.netResult(), "124 × (97 − 100.10) − 1");
        assertTrue(result.openAtEnd().isEmpty(), "the slot is free again");
        assertSame("99614.60", cashOn(result, LAST), "100000 − 385.40");
    }

    @Test
    void gapInsideASeriesIsNotAnEnd() {
        Simulation.Result result = run(without(28, 46), config("100000").build()); // 19 sessions

        assertTrue(result.trades().isEmpty());
        assertEquals(List.of("AAA"), result.openAtEnd());
    }

    @Test
    void whatIsDoneBeforeAnEndedSeriesIsClosedDoesNotDependOnLaterBars() {
        List<Simulation.Day> ended = run(without(28, LAST), config("100000").build()).days();
        List<Simulation.Day> resumed = run(without(28, 46), config("100000").build()).days();

        assertEquals(resumed.subList(0, 46 - 24 + 1), ended.subList(0, 46 - 24 + 1));
    }

    @Test
    void twoShortGapsAreNotAddedUp() {
        Map<Integer, DailyBar> changed = without(27, 37);
        changed.putAll(without(39, 49));

        assertTrue(run(changed, config("100000").build()).trades().isEmpty(), "11 + 11 sessions, a bar between");
    }

    @Test
    void anUnfilledExitIsForgottenWhenTheSymbolIsBoughtAgain() {
        // sold at day 28's open after the unfilled exit of day 27; bought again on day 31, flat from then on
        Map<Integer, DailyBar> changed = Map.of(27, bar(27, "80", "85", "75", "78"));

        Simulation.Result result = run(changed, config("100000").exitLimitPct(d("0.02")).build(),
                LiquidityFilter::passes, Set.of(day(24), day(30)));

        assertEquals(1, result.trades().size(), "the second position is not sold");
        assertEquals(day(28), result.trades().get(0).exitDay());
        assertEquals(List.of("AAA"), result.openAtEnd());
    }

    @Test
    void theGivenLiquidityTestDecidesTheUniverse() {
        Simulation.Result none = run(Map.of(), config("100000").build(), view -> false, Set.of(day(24)));

        assertTrue(none.openAtEnd().isEmpty(), "AAA passes the default test but not this one");
        assertEquals(List.of("AAA"), run(Map.of(), config("100000").build()).openAtEnd());
    }

    @Test
    void theRandomControlUsesTheGivenLiquidityTest() {
        Map<Integer, DailyBar> changed = Map.of(27, bar(27, "80", "85", "75", "78"));
        Map<String, List<DailyBar>> bars = Map.of("AAA", series(changed));
        ListedUniverse universe = new ListedUniverse(List.of(new ListedUniverse.Listing("AAA", day(0), null)));

        assertTrue(Benchmarks.randomControl(config("100000").build(), universe, bars, bars, day(24), day(LAST))
                .medianExpectancy().signum() < 0, "R0 buys AAA and is stopped out");
        assertSame("0", Benchmarks.randomControl(config("100000").build(), universe, bars, bars, day(24), day(LAST),
                view -> false).medianExpectancy(), "nothing to buy");
    }

    @Test
    void theLiquidityThresholdsAreTheGivenOnes() {
        PointInTimeBars.BarView view = new PointInTimeBars(series(Map.of())).view(day(24)); // 100 USD, 100 M a day

        assertTrue(LiquidityFilter.passes(view, d("100"), d("100000000")));
        assertFalse(LiquidityFilter.passes(view, d("100.01"), d("100000000")));
        assertFalse(LiquidityFilter.passes(view, d("100"), d("100000001")));
    }

    @Test
    void unfilledStopLimitSellsAtTheNextOpen() {
        // day 27 gaps to 80; the limit 92.10 × 0.98 = 90.258 is not reached again; day 28 opens at 70
        Map<Integer, DailyBar> changed = Map.of(
                27, bar(27, "80", "85", "75", "78"), 28, bar(28, "70", "72", "68", "71"));

        BacktestTrade limit = run(changed, config("100000").exitLimitPct(d("0.02")).build()).trades().get(0);
        BacktestTrade market = run(changed, config("100000").build()).trades().get(0);

        assertEquals(day(28), limit.exitDay());
        assertEquals(ExitType.EXIT_STOP, limit.exitType());
        assertFalse(limit.cashInLieu());
        assertSame("69.93", limit.rawExit(), "70 less 10 bps");
        assertEquals(day(27), market.exitDay(), "the default sells at the gap's open");
        assertSame("79.92", market.rawExit(), "80 less 10 bps");
    }

    @Test
    void unfilledStopLimitOfAnEndedSeriesIsPaidOut() {
        Map<Integer, DailyBar> changed = without(28, LAST);
        changed.put(27, bar(27, "80", "85", "75", "78"));

        BacktestTrade trade = run(changed, config("100000").exitLimitPct(d("0.02")).build()).trades().get(0);

        assertTrue(trade.cashInLieu());
        assertSame("78", trade.rawExit(), "the last close");
    }

    @Test
    void monthlyCostIsTakenOnTheFirstTradingDayOfEachMonth() {
        // day 24 = January 25, day 31 = February 1; nothing is bought: 200 is below one share's 30 % cap
        Simulation.Result result = run(Map.of(), config("200").monthlyCost(d("10")).build());

        assertSame("190", cashOn(result, 24), "the first month is paid on the first day");
        assertSame("190", cashOn(result, 30), "once a month");
        assertSame("180", cashOn(result, 31), "February");
        assertSame("180", cashOn(result, LAST), "once a month");
    }

    @Test
    void accountEatenByTheMonthlyCostOpensNothing() {
        Simulation.Result result = run(Map.of(), config("200").monthlyCost(d("250")).build());

        assertTrue(result.trades().isEmpty());
        assertTrue(result.openAtEnd().isEmpty());
        assertEquals(0, result.skippedSize(), "no candidate is even decided");
    }

    @Test
    void refusesSettingsOutOfRange() {
        assertThrows(IllegalArgumentException.class, () -> config("200").exitLimitPct(d("-0.01")).build());
        assertThrows(IllegalArgumentException.class, () -> config("200").exitLimitPct(d("1")).build());
        assertThrows(IllegalArgumentException.class, () -> config("200").monthlyCost(d("-1")).build());
        assertThrows(IllegalArgumentException.class, () -> config("200").monthlyCost(null).build());
    }
}
