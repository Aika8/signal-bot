package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.Bootstrap;
import io.github.signalbot.application.lab.TimeSplits;
import io.github.signalbot.application.lab.TimeSplits.Period;
import io.github.signalbot.application.review.Drawdown;
import io.github.signalbot.application.review.Expectancy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-018: the markdown report of a fixed input. */
class BacktestReportTest {

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static List<BigDecimal> rs(String... values) {
        return Arrays.stream(values).map(BigDecimal::new).toList();
    }

    private static BacktestMetrics metrics(List<BigDecimal> rs, Optional<Bootstrap.Interval> interval,
                                           String gross, String fees, Optional<BigDecimal> feeShare) {
        return new BacktestMetrics(Expectancy.of(rs), interval, Drawdown.of(rs), d(gross), d(fees), feeShare);
    }

    private static BacktestReport.Input input() {
        BacktestMetrics train = metrics(rs("2", "-1", "1.5", "-1"), Optional.of(new Bootstrap.Interval(-0.75, 1.25)),
                "120.50", "10.25", Optional.of(d("0.0851")));
        BacktestMetrics test = metrics(rs("-1", "3", "-1"), Optional.of(new Bootstrap.Interval(-1.0, 1.6667)),
                "90.00", "7.50", Optional.of(d("0.0833")));
        BacktestReport.PeriodResult trainResult = new BacktestReport.PeriodResult(train,
                new Benchmarks.RandomControl(List.of(d("0.1"), d("-0.1")), d("0.0000")),
                new Benchmarks.BuyAndHold("SPY", LocalDate.of(2016, 1, 4), LocalDate.of(2021, 12, 31),
                        d("118.4321"), d("33.7100")));
        BacktestReport.PeriodResult testResult = new BacktestReport.PeriodResult(test,
                new Benchmarks.RandomControl(List.of(d("-0.05"), d("-0.15")), d("-0.1000")),
                new Benchmarks.BuyAndHold("SPY", LocalDate.of(2022, 1, 3), LocalDate.of(2025, 12, 31),
                        d("57.1234"), d("24.5000")));
        return new BacktestReport.Input("R1", "lookback=20 rank=60", new Period(LocalDate.of(2015, 1, 1),
                LocalDate.of(2025, 12, 31)),
                TimeSplits.holdout(LocalDate.of(2016, 1, 1), LocalDate.of(2025, 12, 31), LocalDate.of(2022, 1, 1)),
                d("9500.00"), trainResult, testResult,
                new RuleStatus(RuleStatus.Status.CANDIDATE, "3 test trades < 30; interval of E [-1.00, 1.67] includes 0"),
                Simulation.BLACKOUT_NOT_APPLIED, 3);
    }

    @Test
    void showsTheRuleThePeriodsAndTheEquity() {
        String report = BacktestReport.format(input());

        assertTrue(report.contains("- Rule: R1\n"), report);
        assertTrue(report.contains("- Parameters: lookback=20 rank=60\n"), report);
        assertTrue(report.contains("- Data range: 2015-01-01 … 2025-12-31\n"), report);
        assertTrue(report.contains("- Train period: 2016-01-01 … 2021-12-31\n"), report);
        assertTrue(report.contains("- Test period: 2022-01-01 … 2025-12-31\n"), report);
        assertTrue(report.contains("- Start equity: 9500.00\n"), report);
        assertTrue(report.contains("- Variants: 3\n"), report);
    }

    @Test
    void showsTheMetricsOfBothPeriods() {
        String report = BacktestReport.format(input());

        assertTrue(report.contains("| trades | 4 | 3 |\n"), report);
        assertTrue(report.contains("| win rate | 0.5000 | 0.3333 |\n"), report);
        assertTrue(report.contains("| average win (R) | 1.7500 | 3.0000 |\n"), report);
        assertTrue(report.contains("| average loss (R) | 1.0000 | 1.0000 |\n"), report);
        assertTrue(report.contains("| E (R) | 0.3750 | 0.3333 |\n"), report);
        assertTrue(report.contains("| 95 % interval of E (R) | [-0.7500, 1.2500] | [-1.0000, 1.6667] |\n"), report);
        assertTrue(report.contains("| max drawdown (R) | 1.0000 | 1.0000 |\n"), report);
        assertTrue(report.contains("| gross result | 120.50 | 90.00 |\n"), report);
        assertTrue(report.contains("| fees | 10.25 | 7.50 |\n"), report);
        assertTrue(report.contains("| fee share of gross | 0.0851 | 0.0833 |\n"), report);
    }

    @Test
    void showsR0AndSpy() {
        String report = BacktestReport.format(input());

        assertTrue(report.contains("| R0 median E (R), seeds 1…20 | 0.0000 | -0.1000 |\n"), report);
        assertTrue(report.contains("| SPY buy-and-hold total return (%) | 118.4321 | 57.1234 |\n"), report);
        assertTrue(report.contains("| SPY buy-and-hold max drawdown (%) | 33.7100 | 24.5000 |\n"), report);
    }

    @Test
    void showsTheStatusWithItsReasonAndTheNotes() {
        String report = BacktestReport.format(input());

        assertTrue(report.contains(
                "Status: CANDIDATE — 3 test trades < 30; interval of E [-1.00, 1.67] includes 0\n"), report);
        assertTrue(report.contains("- Earnings blackout: not applied (no data)\n"), report);
        assertTrue(report.contains(
                "Survivorship: delisted companies are missing from the data; results are biased upwards.\n"), report);
        assertTrue(report.contains("Universe: Alpaca's tradable us_equity list (ETFs included).\n"), report);
    }

    @Test
    void theSameInputGivesTheSameBytes() {
        byte[] first = BacktestReport.format(input()).getBytes(StandardCharsets.UTF_8);
        byte[] second = BacktestReport.format(input()).getBytes(StandardCharsets.UTF_8);

        assertArrayEquals(first, second);
    }

    @Test
    void noTradesShowNoIntervalAndNoFeeShare() {
        BacktestReport.Input base = input();
        BacktestMetrics empty = BacktestMetrics.of(List.of());
        BacktestReport.PeriodResult emptyTest = new BacktestReport.PeriodResult(empty, base.test().r0(),
                base.test().spy());
        BacktestReport.Input noTrades = new BacktestReport.Input(base.ruleId(), "", base.dataRange(), base.split(),
                base.startEquity(), base.train(), emptyTest, new RuleStatus(RuleStatus.Status.NOISE, "no trades"),
                Simulation.BLACKOUT_APPLIED, 1);

        String report = BacktestReport.format(noTrades);

        assertTrue(report.contains("- Parameters: none\n"), report);
        assertTrue(report.contains("| trades | 4 | 0 |\n"), report);
        assertTrue(report.contains("| 95 % interval of E (R) | [-0.7500, 1.2500] | n/a |\n"), report);
        assertTrue(report.contains("| fee share of gross | 0.0851 | n/a |\n"), report);
        assertTrue(report.contains("- Earnings blackout: applied ("
                + SimulationConfig.EARNINGS_BLACKOUT_TRADING_DAYS + " trading days)\n"), report);
        assertTrue(report.contains("Status: NOISE — no trades\n"), report);
    }

    @Test
    void refusesFewerThanOneVariant() {
        BacktestReport.Input base = input();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new BacktestReport.Input(base.ruleId(), base.ruleParameters(), base.dataRange(), base.split(),
                        base.startEquity(), base.train(), base.test(), base.status(), base.earningsBlackout(), 0));
        assertEquals("variants must be at least 1: 0", e.getMessage());
    }
}
