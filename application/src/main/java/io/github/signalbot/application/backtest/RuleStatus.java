package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.MultipleTesting;
import io.github.signalbot.application.lab.SampleStats;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The status of an entry rule after a backtest, fixed before the first run (DECISIONS.md, D-010 §8). It is decided
 * on the <b>test</b> period, with the train period only supplying the t statistic:
 *
 * <ul>
 *   <li><b>VERIFIED</b> — at least {@link #MIN_TEST_TRADES} test trades, the lower bound of E's interval above 0,
 *       the train t of the mean R positive and at least the Bonferroni bar for the variants logged for this rule
 *       ({@link MultipleTesting#requiredAbsT} at {@link #ALPHA}), and test E above R0's median E;</li>
 *   <li><b>CANDIDATE</b> — the train bar is met and test E is above 0, but the interval includes 0 or there are
 *       fewer than {@link #MIN_TEST_TRADES} trades;</li>
 *   <li><b>NOISE</b> — anything else.</li>
 * </ul>
 *
 * <p>The thresholds are D-010's, not chosen here; the sign of the train t is D-012's: a rule that lost money on
 * train with a large {@code |t|} has not met the bar. A train sample without a t statistic (fewer than two trades, or
 * all equal, see {@link SampleStats}) does not meet the bar. A run that meets everything except "E above R0's
 * median" is NOISE: D-010 gives CANDIDATE only for a wide interval or too few trades (and then regardless of R0).
 *
 * <p>Pure: no framework, no I/O.
 *
 * @param status the status
 * @param reason the criteria that decided it, one line, for the report
 */
public record RuleStatus(Status status, String reason) {

    /** The statuses of D-010 §8; {@link Enum#name()} is the text {@link RunLog} writes. */
    public enum Status { VERIFIED, CANDIDATE, NOISE }

    /** D-010 §8: "at least 30 trades" in the test period. */
    public static final int MIN_TEST_TRADES = 30;
    /** D-010 §8 / SB-506: the family-wise level of the Bonferroni bar on the train t. */
    public static final double ALPHA = 0.05;

    public RuleStatus {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(reason, "reason");
    }

    /**
     * Decides the status of a rule.
     *
     * @param train              the statistics of the train trades' R (for the t of the mean R)
     * @param test               the metrics of the test trades
     * @param variants           the variants logged for this rule, the current run included ({@link RunLog})
     * @param r0MedianExpectancy R0's median E over its seeds, on the same test period
     * @throws NullPointerException     if an argument is null
     * @throws IllegalArgumentException if {@code variants < 1}
     */
    public static RuleStatus of(SampleStats train, BacktestMetrics test, int variants,
                                BigDecimal r0MedianExpectancy) {
        Objects.requireNonNull(train, "train");
        Objects.requireNonNull(test, "test");
        Objects.requireNonNull(r0MedianExpectancy, "r0MedianExpectancy");
        if (variants < 1) {
            throw new IllegalArgumentException("variants must be at least 1: " + variants);
        }
        double bar = MultipleTesting.requiredAbsT(variants, ALPHA);
        int n = test.expectancy().n();
        BigDecimal e = test.expectancy().expectancy();

        boolean trainBar = train.t().isPresent() && train.t().getAsDouble() >= bar;
        boolean enoughTrades = n >= MIN_TEST_TRADES;
        boolean intervalAboveZero = test.expectancyInterval().map(i -> i.lo() > 0.0).orElse(false);
        boolean positiveE = e.signum() > 0;
        boolean beatsR0 = e.compareTo(r0MedianExpectancy) > 0;

        List<String> failed = new ArrayList<>();
        if (!trainBar) {
            failed.add("train t " + (train.t().isPresent() ? fmt(train.t().getAsDouble()) : "n/a")
                    + " < " + fmt(bar) + " for " + variants + " variant(s)");
        }
        if (!positiveE) {
            failed.add("test E " + e.toPlainString() + " not > 0");
        }
        if (!enoughTrades) {
            failed.add(n + " test trades < " + MIN_TEST_TRADES);
        }
        if (!intervalAboveZero) {
            failed.add("interval of E " + test.expectancyInterval().map(i -> "[" + fmt(i.lo()) + ", " + fmt(i.hi())
                    + "]").orElse("empty") + " includes 0");
        }
        if (!beatsR0) {
            failed.add("test E " + e.toPlainString() + " not > R0 median " + r0MedianExpectancy.toPlainString());
        }

        if (failed.isEmpty()) {
            return new RuleStatus(Status.VERIFIED, n + " test trades, interval of E above 0, train t "
                    + fmt(train.t().getAsDouble()) + " >= " + fmt(bar) + " for " + variants
                    + " variant(s), test E " + e.toPlainString() + " > R0 median "
                    + r0MedianExpectancy.toPlainString());
        }
        // CANDIDATE needs the shortfall to be the interval or the trade count; R0 is not one of its conditions.
        Status status = trainBar && positiveE && (!enoughTrades || !intervalAboveZero)
                ? Status.CANDIDATE
                : Status.NOISE;
        return new RuleStatus(status, String.join("; ", failed));
    }

    private static String fmt(double x) {
        return String.format(Locale.ROOT, "%.2f", x);
    }
}
