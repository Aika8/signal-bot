package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.rules.RandomRule;
import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.RiskLimits;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-015: R0's median E over seeds 1…20, and buy-and-hold of a total-return series. */
class BenchmarksTest {

    private static final LocalDate FIRST = LocalDate.of(2024, 1, 1);
    private static final int LAST = 90;
    private static final List<String> SYMBOLS = List.of("AAA", "BBB", "CCC", "DDD", "EEE", "FFF");
    private static final FeeFunction CENT_PER_SHARE = (qty, notional) -> qty.multiply(new BigDecimal("0.01"));

    private static LocalDate day(int i) {
        return FIRST.plusDays(i);
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static void assertSame(String expected, BigDecimal actual, String what) {
        assertEquals(0, d(expected).compareTo(actual), what + ": expected " + expected + ", was " + actual);
    }

    /** A deterministic zig-zag walk around 50 that differs per symbol: some trades stop out, some run. */
    private static List<DailyBar> walk(int k) {
        List<DailyBar> bars = new ArrayList<>();
        BigDecimal close = d("50");
        for (int i = 0; i <= LAST; i++) {
            BigDecimal open = close;
            int step = (i * (k + 3) * 7 + k * 5) % 13 - 6;
            BigDecimal delta = BigDecimal.valueOf(step).multiply(d("0.25")).add(BigDecimal.valueOf(k - 2, 1));
            close = open.add(delta).max(d("20"));
            BigDecimal high = open.max(close).add(d("0.5"));
            BigDecimal low = open.min(close).subtract(d("0.5"));
            bars.add(new DailyBar(day(i), open, high, low, close, 2_000_000));
        }
        return bars;
    }

    private static Map<String, List<DailyBar>> series() {
        Map<String, List<DailyBar>> out = new TreeMap<>();
        for (int k = 0; k < SYMBOLS.size(); k++) {
            out.put(SYMBOLS.get(k), walk(k));
        }
        return out;
    }

    private static ListedUniverse universe() {
        return new ListedUniverse(SYMBOLS.stream().map(s -> new ListedUniverse.Listing(s, day(0), null)).toList());
    }

    private static SimulationConfig config() {
        return new SimulationConfig(d("100000"), true, 10, CENT_PER_SHARE, RiskLimits.defaults());
    }

    private static Benchmarks.RandomControl control() {
        Map<String, List<DailyBar>> bars = series();
        return Benchmarks.randomControl(config(), universe(), bars, bars, day(35), day(LAST));
    }

    @Test
    void randomControlIsTheMedianEOfSeedsOneToTwentyOnTheSameDataAndConfig() {
        Map<String, List<DailyBar>> bars = series();
        List<BigDecimal> expected = new ArrayList<>();
        for (int seed = 1; seed <= 20; seed++) {
            Simulation.Result result = new Simulation(config())
                    .run(new RandomRule(seed), universe(), bars, bars, day(35), day(LAST));
            expected.add(BacktestMetrics.of(result.trades()).expectancy().expectancy());
        }

        Benchmarks.RandomControl control = control();

        assertEquals(20, control.expectancies().size());
        for (int i = 0; i < 20; i++) {
            assertSame(expected.get(i).toPlainString(), control.expectancies().get(i), "E of seed " + (i + 1));
        }
        assertTrue(expected.stream().map(BigDecimal::stripTrailingZeros).distinct().count() > 1,
                "the seeds must give different E, or the median proves nothing: " + expected);
        List<BigDecimal> sorted = expected.stream().sorted().toList();
        BigDecimal median = sorted.get(9).add(sorted.get(10)).divide(BigDecimal.TWO, 4, RoundingMode.HALF_UP);
        assertSame(median.toPlainString(), control.medianExpectancy(), "median of the 10th and 11th E");
        assertEquals(4, control.medianExpectancy().scale());
    }

    @Test
    void randomControlIsDeterministic() {
        assertEquals(control(), control());
    }

    /** Day 0 is outside the period; inside it the curve is open 100, closes 90, 110, 99, 120, 102. */
    private static List<DailyBar> spy() {
        return List.of(
                new DailyBar(day(0), d("50"), d("60"), d("40"), d("55"), 1),
                new DailyBar(day(1), d("100"), d("101"), d("89"), d("90"), 1),
                new DailyBar(day(2), d("90"), d("111"), d("90"), d("110"), 1),
                new DailyBar(day(3), d("110"), d("110"), d("98"), d("99"), 1),
                new DailyBar(day(4), d("99"), d("121"), d("99"), d("120"), 1),
                new DailyBar(day(5), d("120"), d("120"), d("100"), d("102"), 1),
                new DailyBar(day(6), d("102"), d("130"), d("102"), d("130"), 1));
    }

    @Test
    void buyAndHoldGoesFromTheFirstOpenToTheLastCloseOfThePeriod() {
        Benchmarks.BuyAndHold spy = Benchmarks.buyAndHold(spy(), day(1), day(5));

        assertEquals("SPY", spy.symbol());
        assertEquals(day(1), spy.first());
        assertEquals(day(5), spy.last());
        assertSame("2", spy.totalReturnPct(), "102 ÷ 100 − 1");
        // falls: 100 → 90 = 10 %, 110 → 99 = 10 %, 120 → 102 = 15 %
        assertSame("15", spy.maxDrawdownPct(), "largest fall below the running peak");
        assertEquals(4, spy.totalReturnPct().scale());
        assertEquals(4, spy.maxDrawdownPct().scale());
    }

    @Test
    void buyAndHoldTakesTheBarsInsideACalendarPeriodAndRoundsHalfUp() {
        // the period starts on a day without a bar: the first bar inside it is day 1
        Benchmarks.BuyAndHold spy = Benchmarks.buyAndHold("XYZ", spy().subList(1, 7), day(0), day(3));

        assertEquals("XYZ", spy.symbol());
        assertEquals(day(1), spy.first());
        assertEquals(day(3), spy.last());
        assertSame("-1", spy.totalReturnPct(), "99 ÷ 100 − 1");
        // 110 → 99 = 10 % is the largest fall (100 → 90 is 10 % too)
        assertSame("10", spy.maxDrawdownPct(), "drawdown");

        List<DailyBar> third = List.of(new DailyBar(day(1), d("3"), d("4"), d("3"), d("4"), 1));
        assertSame("33.3333", Benchmarks.buyAndHold(third, day(1), day(1)).totalReturnPct(), "4 ÷ 3 − 1");
        List<DailyBar> twoThirds = List.of(new DailyBar(day(1), d("3"), d("5"), d("3"), d("5"), 1));
        assertSame("66.6667", Benchmarks.buyAndHold(twoThirds, day(1), day(1)).totalReturnPct(), "5 ÷ 3 − 1");
    }

    @Test
    void buyAndHoldThatOnlyRisesHasNoDrawdownAndIsDeterministic() {
        Benchmarks.BuyAndHold up = Benchmarks.buyAndHold(spy(), day(6), day(6));

        assertSame("27.4510", up.totalReturnPct(), "130 ÷ 102 − 1");
        assertSame("0", up.maxDrawdownPct(), "no fall");
        assertEquals(Benchmarks.buyAndHold(spy(), day(1), day(6)), Benchmarks.buyAndHold(spy(), day(1), day(6)));
    }

    @Test
    void buyAndHoldRefusesAPeriodWithoutBarsUnorderedBarsAndAZeroBase() {
        assertThrows(IllegalArgumentException.class, () -> Benchmarks.buyAndHold(spy(), day(10), day(20)));
        assertThrows(IllegalArgumentException.class, () -> Benchmarks.buyAndHold(List.of(), day(0), day(5)));
        assertThrows(IllegalArgumentException.class, () -> Benchmarks.buyAndHold(spy(), day(5), day(1)));
        List<DailyBar> unordered = List.of(spy().get(2), spy().get(1));
        assertThrows(IllegalArgumentException.class, () -> Benchmarks.buyAndHold(unordered, day(0), day(5)));
        List<DailyBar> zero = List.of(new DailyBar(day(1), d("0"), d("1"), d("0"), d("1"), 1));
        assertThrows(IllegalArgumentException.class, () -> Benchmarks.buyAndHold(zero, day(1), day(1)));
    }
}
