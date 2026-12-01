package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.RuleStatus.Status;
import io.github.signalbot.application.lab.Bootstrap;
import io.github.signalbot.application.lab.MultipleTesting;
import io.github.signalbot.application.lab.SampleStats;
import io.github.signalbot.application.review.Drawdown;
import io.github.signalbot.application.review.Expectancy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RuleStatusTest {

    /** Train statistics with the given t (blank = no t). */
    private static SampleStats train(String t) {
        return new SampleStats(40, 0.2, 0.5,
                t == null || t.isBlank() ? OptionalDouble.empty() : OptionalDouble.of(Double.parseDouble(t)));
    }

    /** Test metrics with n trades, E and the interval [lo, hi] (blank lo = no interval). */
    private static BacktestMetrics test(int n, String e, String lo, String hi) {
        BigDecimal z = BigDecimal.ZERO;
        Expectancy expectancy = new Expectancy(n, 0, 0, z, z, z, new BigDecimal(e));
        Optional<Bootstrap.Interval> interval = lo == null || lo.isBlank()
                ? Optional.empty()
                : Optional.of(new Bootstrap.Interval(Double.parseDouble(lo), Double.parseDouble(hi)));
        return new BacktestMetrics(expectancy, interval, new Drawdown(z, 0), z, z, Optional.empty());
    }

    /** One row per case of D-010 §8. Bar: 1.96 for 1 variant, 2.24 for 2, 2.81 for 10. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = ';', value = {
        // case;                                          train t; variants; n; E; lo; hi; R0 median; status
        "all four criteria met;                              2.5;  1; 30; 0.30;  0.05; 0.55; 0.10; VERIFIED",
        "negative train t counts by its absolute value;     -2.5;  1; 30; 0.30;  0.05; 0.55; 0.10; VERIFIED",
        "many trades, well above everything;                 4.0; 10; 120; 0.40; 0.20; 0.60; 0.00; VERIFIED",
        "29 test trades;                                     2.5;  1; 29; 0.30;  0.05; 0.55; 0.10; CANDIDATE",
        "interval lower bound exactly 0;                     2.5;  1; 30; 0.30;  0.00; 0.60; 0.10; CANDIDATE",
        "interval includes 0;                                2.5;  1; 50; 0.10; -0.05; 0.25; 0.00; CANDIDATE",
        "few trades and wide interval;                       2.5;  1; 10; 0.20; -0.30; 0.70; 0.10; CANDIDATE",
        "few trades, even below R0;                          2.5;  1; 10; 0.20; -0.30; 0.70; 0.50; CANDIDATE",
        "E equal to R0's median;                             2.5;  1; 30; 0.30;  0.05; 0.55; 0.30; NOISE",
        "E below R0's median;                                2.5;  1; 30; 0.30;  0.05; 0.55; 0.40; NOISE",
        "train |t| below the bar for one variant;            1.9;  1; 30; 0.30;  0.05; 0.55; 0.10; NOISE",
        "train |t| meets 1 variant but not 10;               2.5; 10; 30; 0.30;  0.05; 0.55; 0.10; NOISE",
        "train |t| below the bar, few trades;                1.0;  1; 10; 0.20; -0.30; 0.70; 0.10; NOISE",
        "no train t;                                            ;  1; 30; 0.30;  0.05; 0.55; 0.10; NOISE",
        "test E zero;                                        2.5;  1; 30; 0.00; -0.10; 0.10; -0.10; NOISE",
        "test E negative;                                    2.5;  1; 30; -0.20; -0.40; -0.05; -0.30; NOISE",
        "no test trades;                                     2.5;  1;  0; 0.00;      ;     ; -0.10; NOISE",
    })
    void reproducesD010(String name, String t, int variants, int n, String e, String lo, String hi, String r0,
                        Status expected) {
        RuleStatus status = RuleStatus.of(train(t), test(n, e, lo, hi), variants, new BigDecimal(r0));

        assertEquals(expected, status.status(), status.reason());
        assertFalse(status.reason().isBlank());
    }

    @Test
    void trainTExactlyAtTheBarMeetsIt() {
        double bar = MultipleTesting.requiredAbsT(2, RuleStatus.ALPHA);

        RuleStatus status = RuleStatus.of(new SampleStats(40, 0.2, 0.5, OptionalDouble.of(bar)),
                test(30, "0.30", "0.05", "0.55"), 2, new BigDecimal("0.10"));

        assertEquals(Status.VERIFIED, status.status());
    }

    @Test
    void trainTFromRealSampleStats() {
        // [1, 2, 3, 4, 5]: t = 3 / (sqrt(2.5) / sqrt(5)) ≈ 4.24, above the bar for 100 variants (3.48).
        SampleStats stats = SampleStats.of(new double[] {1, 2, 3, 4, 5});

        RuleStatus status = RuleStatus.of(stats, test(30, "0.30", "0.05", "0.55"), 100, new BigDecimal("0.10"));

        assertEquals(Status.VERIFIED, status.status());
    }

    @Test
    void thresholdsAreD010s() {
        assertEquals(30, RuleStatus.MIN_TEST_TRADES);
        assertEquals(0.05, RuleStatus.ALPHA);
    }

    @Test
    void statusNamesAreTheOnesTheRunLogWrites() {
        Set<String> names = Arrays.stream(Status.values()).map(Enum::name).collect(Collectors.toSet());

        assertEquals(RunLog.STATUSES, names);
    }

    @Test
    void refusesFewerThanOneVariant() {
        assertThrows(IllegalArgumentException.class,
                () -> RuleStatus.of(train("2.5"), test(30, "0.30", "0.05", "0.55"), 0, BigDecimal.ZERO));
    }

    @Test
    void refusesNullArguments() {
        BacktestMetrics metrics = test(30, "0.30", "0.05", "0.55");
        assertThrows(NullPointerException.class, () -> RuleStatus.of(null, metrics, 1, BigDecimal.ZERO));
        assertThrows(NullPointerException.class, () -> RuleStatus.of(train("2.5"), null, 1, BigDecimal.ZERO));
        assertThrows(NullPointerException.class, () -> RuleStatus.of(train("2.5"), metrics, 1, null));
    }
}
