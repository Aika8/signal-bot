package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.Bootstrap;
import io.github.signalbot.application.review.Drawdown;
import io.github.signalbot.application.review.Expectancy;
import io.github.signalbot.application.trigger.ExitType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BacktestMetricsTest {

    private static final LocalDate DAY = LocalDate.of(2023, 3, 1);

    /** A closed trade with 1R = 100: net = r × 100, fees as given. */
    private static BacktestTrade trade(String r, String fees) {
        BigDecimal rr = new BigDecimal(r);
        BigDecimal one = new BigDecimal("10");
        return new BacktestTrade("AAA", DAY, DAY.plusDays(1), DAY.plusDays(5), ExitType.EXIT_STOP, 10, 10,
                one, one, one, one, one, one,
                new BigDecimal(fees), rr.multiply(new BigDecimal("100")), new BigDecimal("100"), rr);
    }

    private static final List<BacktestTrade> TRADES = List.of(
            trade("2", "2"), trade("-1", "2"), trade("0", "2"), trade("1.5", "2"), trade("-1", "2"));

    @Test
    void tradeStatisticsComeFromExpectancy() {
        Expectancy e = BacktestMetrics.of(TRADES).expectancy();

        assertEquals(5, e.n());
        assertEquals(2, e.wins());
        assertEquals(2, e.losses());
        assertEquals(new BigDecimal("0.4000"), e.winRate());
        assertEquals(new BigDecimal("1.7500"), e.avgWin());
        assertEquals(new BigDecimal("1.0000"), e.avgLoss());
        assertEquals(new BigDecimal("0.3000"), e.expectancy());
        assertEquals(Expectancy.of(TRADES.stream().map(BacktestTrade::r).toList()), e);
    }

    @Test
    void intervalIsTheFixedSeedBootstrapOfTheRs() {
        BacktestMetrics metrics = BacktestMetrics.of(TRADES);

        Bootstrap.Interval expected = Bootstrap.meanInterval(new double[] {2, -1, 0, 1.5, -1},
                0.95, BacktestMetrics.RESAMPLES, BacktestMetrics.SEED);
        assertEquals(Optional.of(expected), metrics.expectancyInterval());
        assertTrue(expected.contains(0.3));
        assertEquals(metrics.expectancyInterval(), BacktestMetrics.of(TRADES).expectancyInterval());
    }

    @Test
    void drawdownComesFromDrawdownInClosingOrder() {
        Drawdown d = BacktestMetrics.of(TRADES).drawdown();

        // curve 2, 1, 1, 2.5, 1.5: the deepest fall is 1R
        assertEquals(new BigDecimal("1.0000"), d.maxDrawdownR());
        assertEquals(1, d.longestLosingStreak());

        List<BacktestTrade> reordered = new ArrayList<>(TRADES);
        reordered.add(0, reordered.remove(3)); // 1.5, 2, -1, 0, -1: losses after the peak 3.5 sum to 2
        assertEquals(new BigDecimal("2.0000"), BacktestMetrics.of(reordered).drawdown().maxDrawdownR());
    }

    @Test
    void feesAreAShareOfTheGrossResult() {
        BacktestMetrics metrics = BacktestMetrics.of(TRADES);

        // net 200 − 100 + 0 + 150 − 100 = 150, fees 5 × 2 = 10, gross 160
        assertEquals(0, new BigDecimal("10").compareTo(metrics.fees()));
        assertEquals(0, new BigDecimal("160").compareTo(metrics.grossResult()));
        assertEquals(Optional.of(new BigDecimal("0.0625")), metrics.feeShare());
    }

    @Test
    void noFeeShareWhenTheGrossResultIsNotAboveZero() {
        BacktestMetrics losing = BacktestMetrics.of(List.of(trade("-1", "3"), trade("0.5", "3")));
        assertEquals(0, new BigDecimal("-44").compareTo(losing.grossResult()));
        assertEquals(Optional.empty(), losing.feeShare());

        BacktestMetrics flat = BacktestMetrics.of(List.of(trade("-0.02", "2")));
        assertEquals(0, BigDecimal.ZERO.compareTo(flat.grossResult()));
        assertEquals(Optional.empty(), flat.feeShare());
    }

    @Test
    void noTradesGiveNZeroAndAnEmptyInterval() {
        BacktestMetrics metrics = BacktestMetrics.of(List.of());

        assertEquals(0, metrics.expectancy().n());
        assertEquals(Optional.empty(), metrics.expectancyInterval());
        assertEquals(new BigDecimal("0.0000"), metrics.drawdown().maxDrawdownR());
        assertEquals(0, metrics.drawdown().longestLosingStreak());
        assertEquals(0, BigDecimal.ZERO.compareTo(metrics.grossResult()));
        assertEquals(0, BigDecimal.ZERO.compareTo(metrics.fees()));
        assertEquals(Optional.empty(), metrics.feeShare());
    }

    @Test
    void nullTradesAreRefused() {
        assertThrows(NullPointerException.class, () -> BacktestMetrics.of(null));
        assertThrows(NullPointerException.class, () -> BacktestMetrics.of(Arrays.asList(trade("1", "1"), null)));
    }
}
