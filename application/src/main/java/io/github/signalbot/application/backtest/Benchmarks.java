package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.application.backtest.rules.RandomRule;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.MarketUniverse;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * The two benchmarks every backtest report shows next to a rule (DECISIONS.md, D-010 §8).
 *
 * <ul>
 *   <li><b>R0</b> ({@link #randomControl}): the random control {@link RandomRule} run through the same
 *       {@link Simulation} on the same data and config with the seeds {@link #FIRST_SEED}…{@link #LAST_SEED}; each
 *       run's E comes from {@link BacktestMetrics}, and the benchmark is their median.</li>
 *   <li><b>Buy-and-hold</b> ({@link #buyAndHold}): a total-return series (SPY by default, the store's benchmark
 *       file) bought at the open of the first bar in the period and held to the close of the last: the total return
 *       and the maximum drawdown, both in %.</li>
 * </ul>
 *
 * <p>Both are deterministic: R0's seeds are fixed and the simulation has no clock; buy-and-hold is arithmetic on the
 * given bars. Pure: no framework, no I/O.
 */
public final class Benchmarks {

    /** The first seed of R0's runs. */
    public static final int FIRST_SEED = 1;
    /** The last seed of R0's runs (D-010 §8: 20 seeds). */
    public static final int LAST_SEED = 20;
    /** The default buy-and-hold symbol: the benchmark file holds SPY's total-return series (D-010 §6). */
    public static final String DEFAULT_SYMBOL = "SPY";

    private static final int SCALE = 4;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private Benchmarks() {
    }

    /**
     * R0 over the seeds {@link #FIRST_SEED}…{@link #LAST_SEED}.
     *
     * @param expectancies     E in R of each seed's run, in seed order (index 0 is seed {@link #FIRST_SEED})
     * @param medianExpectancy the median of {@code expectancies}: the mean of the two middle values (an even count),
     *                         scale 4, {@link RoundingMode#HALF_UP}
     */
    public record RandomControl(List<BigDecimal> expectancies, BigDecimal medianExpectancy) {
        public RandomControl {
            expectancies = List.copyOf(expectancies);
            Objects.requireNonNull(medianExpectancy, "medianExpectancy");
        }
    }

    /**
     * Buy-and-hold of one total-return series.
     *
     * @param symbol         the series' symbol
     * @param first          the day of the first bar in the period (bought at its open)
     * @param last           the day of the last bar in the period (valued at its close)
     * @param totalReturnPct {@code (last close ÷ first open − 1) × 100}, scale 4, {@link RoundingMode#HALF_UP}
     * @param maxDrawdownPct the largest fall below the running peak, in % of that peak, ≥ 0, scale 4,
     *                       {@link RoundingMode#HALF_UP}; the curve is the first open followed by every close
     */
    public record BuyAndHold(String symbol, LocalDate first, LocalDate last, BigDecimal totalReturnPct,
                             BigDecimal maxDrawdownPct) {
        public BuyAndHold {
            Objects.requireNonNull(symbol, "symbol");
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(last, "last");
            Objects.requireNonNull(totalReturnPct, "totalReturnPct");
            Objects.requireNonNull(maxDrawdownPct, "maxDrawdownPct");
        }
    }

    /**
     * Runs R0 with each seed {@link #FIRST_SEED}…{@link #LAST_SEED} through {@link Simulation#run} with the given
     * config and data, and takes the median of their E ({@link BacktestMetrics#of}).
     *
     * @throws IllegalArgumentException as {@link Simulation#run}
     */
    public static RandomControl randomControl(SimulationConfig config, MarketUniverse universe,
                                              Map<String, List<DailyBar>> adjusted, Map<String, List<DailyBar>> raw,
                                              LocalDate start, LocalDate end) {
        return randomControl(config, universe, adjusted, raw, start, end, LiquidityFilter::passes);
    }

    /**
     * {@link #randomControl(SimulationConfig, MarketUniverse, Map, Map, LocalDate, LocalDate)} on the universe of
     * another liquidity test: R0 must draw from the same universe as the rule it is the control of.
     */
    public static RandomControl randomControl(SimulationConfig config, MarketUniverse universe,
                                              Map<String, List<DailyBar>> adjusted, Map<String, List<DailyBar>> raw,
                                              LocalDate start, LocalDate end,
                                              Predicate<PointInTimeBars.BarView> liquidity) {
        Simulation simulation = new Simulation(config, liquidity);
        List<BigDecimal> expectancies = new ArrayList<>();
        for (int seed = FIRST_SEED; seed <= LAST_SEED; seed++) {
            Simulation.Result result = simulation.run(new RandomRule(seed), universe, adjusted, raw, start, end);
            expectancies.add(BacktestMetrics.of(result.trades()).expectancy().expectancy());
        }
        return new RandomControl(expectancies, median(expectancies));
    }

    /** Buy-and-hold of {@link #DEFAULT_SYMBOL}'s total-return series; see {@link #buyAndHold(String, List, LocalDate, LocalDate)}. */
    public static BuyAndHold buyAndHold(List<DailyBar> totalReturn, LocalDate start, LocalDate end) {
        return buyAndHold(DEFAULT_SYMBOL, totalReturn, start, end);
    }

    /**
     * Buy-and-hold of a total-return series over the bars dated in {@code [start, end]}: bought at the open of the
     * first of them, valued at each close. No fees and no slippage: the benchmark is the market's own return.
     *
     * @param totalReturn the series' bars, oldest first, dates strictly increasing
     * @throws IllegalArgumentException if {@code end} is before {@code start}, the dates are not strictly
     *                                  increasing, no bar falls in the period, or the first open is zero
     */
    public static BuyAndHold buyAndHold(String symbol, List<DailyBar> totalReturn, LocalDate start, LocalDate end) {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(totalReturn, "totalReturn");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("end " + end + " is before start " + start);
        }
        List<DailyBar> period = new ArrayList<>();
        LocalDate previous = null;
        for (DailyBar bar : totalReturn) {
            Objects.requireNonNull(bar, "bar");
            if (previous != null && !bar.date().isAfter(previous)) {
                throw new IllegalArgumentException(symbol + ": bar " + bar.date() + " is not after " + previous);
            }
            previous = bar.date();
            if (!bar.date().isBefore(start) && !bar.date().isAfter(end)) {
                period.add(bar);
            }
        }
        if (period.isEmpty()) {
            throw new IllegalArgumentException(symbol + ": no bar between " + start + " and " + end);
        }
        DailyBar first = period.get(0);
        DailyBar last = period.get(period.size() - 1);
        BigDecimal base = first.open();
        if (base.signum() == 0) {
            throw new IllegalArgumentException(symbol + ": the first open on " + first.date() + " is zero");
        }

        BigDecimal peak = base;
        BigDecimal maxFall = BigDecimal.ZERO;
        for (DailyBar bar : period) {
            BigDecimal value = bar.close();
            if (value.compareTo(peak) > 0) {
                peak = value;
            }
            BigDecimal fall = peak.subtract(value).multiply(HUNDRED).divide(peak, SCALE, ROUNDING);
            if (fall.compareTo(maxFall) > 0) {
                maxFall = fall;
            }
        }
        BigDecimal totalReturnPct = last.close().subtract(base).multiply(HUNDRED).divide(base, SCALE, ROUNDING);
        return new BuyAndHold(symbol, first.date(), last.date(), totalReturnPct, maxFall.setScale(SCALE, ROUNDING));
    }

    private static BigDecimal median(List<BigDecimal> values) {
        List<BigDecimal> sorted = values.stream().sorted().toList();
        int n = sorted.size();
        BigDecimal middle = n % 2 == 1
                ? sorted.get(n / 2)
                : sorted.get(n / 2 - 1).add(sorted.get(n / 2)).divide(BigDecimal.TWO, SCALE, ROUNDING);
        return middle.setScale(SCALE, ROUNDING);
    }
}
