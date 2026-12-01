package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.Bootstrap;
import io.github.signalbot.application.review.Drawdown;
import io.github.signalbot.application.review.Expectancy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The metrics of a backtest report in R (DECISIONS.md, D-010 §8): trades, win rate, average win and loss and E in R
 * with a 95 % bootstrap interval, the maximum drawdown in R, and fees as a share of the gross result.
 *
 * <p>No rule is written here: the trade statistics come from {@link Expectancy}, the interval from
 * {@link Bootstrap#meanInterval} with a fixed seed, the drawdown from {@link Drawdown}. This class only feeds them
 * the R of each trade and sums the money.
 *
 * <ul>
 *   <li>{@code grossResult} = Σ ({@code netResult} + {@code fees}), the result before fees; {@code fees} = Σ fees.</li>
 *   <li>{@code feeShare} = fees ÷ gross result, scale 4, {@link RoundingMode#HALF_UP}; empty when the gross result is
 *       zero or below (fees cannot be a share of nothing, or of a loss).</li>
 *   <li>No trades: {@code expectancy.n()} is 0, the interval is empty, the drawdown is 0, the sums are 0 and the fee
 *       share is empty.</li>
 * </ul>
 *
 * <p>Pure: no framework, no I/O.
 *
 * @param expectancy         n, wins, losses, win rate, average win and loss and E, from {@link Expectancy}
 * @param expectancyInterval the {@link #CONFIDENCE} bootstrap interval of the mean R (= E); empty with no trades
 * @param drawdown           maximum drawdown in R and the longest losing streak, from {@link Drawdown}
 * @param grossResult        sum of the trades' results before fees
 * @param fees               sum of the trades' fees
 * @param feeShare           fees ÷ gross result; empty when the gross result is not above 0
 */
public record BacktestMetrics(Expectancy expectancy, Optional<Bootstrap.Interval> expectancyInterval,
                              Drawdown drawdown, BigDecimal grossResult, BigDecimal fees,
                              Optional<BigDecimal> feeShare) {

    /** Coverage of the interval of E (D-010 §8: 95 %). */
    public static final double CONFIDENCE = 0.95;
    /** Number of bootstrap resamples. */
    public static final int RESAMPLES = 10_000;
    /** The fixed seed of the bootstrap, so the same trades always give the same interval. */
    public static final long SEED = 42L;

    private static final int SCALE = 4;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    public BacktestMetrics {
        Objects.requireNonNull(expectancy, "expectancy");
        Objects.requireNonNull(expectancyInterval, "expectancyInterval");
        Objects.requireNonNull(drawdown, "drawdown");
        Objects.requireNonNull(grossResult, "grossResult");
        Objects.requireNonNull(fees, "fees");
        Objects.requireNonNull(feeShare, "feeShare");
    }

    /**
     * @param trades closed trades in the order they closed (as {@link Simulation.Result#trades()}), not null
     * @throws NullPointerException if {@code trades} or an element is null
     */
    public static BacktestMetrics of(List<BacktestTrade> trades) {
        Objects.requireNonNull(trades, "trades");
        List<BigDecimal> rs = trades.stream().map(t -> Objects.requireNonNull(t, "trade").r()).toList();

        Optional<Bootstrap.Interval> interval = rs.isEmpty()
                ? Optional.empty()
                : Optional.of(Bootstrap.meanInterval(
                        rs.stream().mapToDouble(BigDecimal::doubleValue).toArray(), CONFIDENCE, RESAMPLES, SEED));

        BigDecimal fees = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        for (BacktestTrade trade : trades) {
            fees = fees.add(trade.fees());
            gross = gross.add(trade.netResult()).add(trade.fees());
        }
        Optional<BigDecimal> feeShare = gross.signum() > 0
                ? Optional.of(fees.divide(gross, SCALE, ROUNDING))
                : Optional.empty();

        return new BacktestMetrics(Expectancy.of(rs), interval, Drawdown.of(rs), gross, fees, feeShare);
    }
}
