package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.Bootstrap;
import io.github.signalbot.application.lab.TimeSplits.Period;
import io.github.signalbot.application.lab.TimeSplits.Split;
import io.github.signalbot.application.review.Expectancy;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The markdown report of one backtest run (DECISIONS.md, D-010 §8): the rule and its parameters, the data range,
 * the train and test periods, the starting equity, the metrics of {@link BacktestMetrics} for both periods next to
 * R0 (median E of {@link Benchmarks#randomControl}) and buy-and-hold SPY ({@link Benchmarks#buyAndHold}), the
 * {@link RuleStatus} with its reason, the earnings-blackout note of the simulation, the variant count of
 * {@link RunLog#variants} and the two fixed caveats on survivorship and the universe.
 *
 * <p>Only formatting lives here: every number comes in already computed. The same input gives the same text, byte
 * for byte: numbers print with {@link BigDecimal#toPlainString()} or {@link Locale#ROOT}, lines end with {@code \n}.
 *
 * <p>Pure: no framework, no I/O.
 */
public final class BacktestReport {

    /** D-010 §5: today's list holds today's companies only. */
    public static final String SURVIVORSHIP =
            "Survivorship: delisted companies are missing from the data; results are biased upwards.";
    /** D-010 §5: the universe the rules choose from. */
    public static final String UNIVERSE = "Universe: Alpaca's tradable us_equity list (ETFs included).";

    private static final String NONE = "n/a";

    private BacktestReport() {
    }

    /**
     * The results of one period (train or test).
     *
     * @param metrics the rule's metrics in this period
     * @param r0      R0 with seeds 1…20 on the same data and config in this period
     * @param spy     buy-and-hold of the total-return series in this period
     */
    public record PeriodResult(BacktestMetrics metrics, Benchmarks.RandomControl r0, Benchmarks.BuyAndHold spy) {
        public PeriodResult {
            Objects.requireNonNull(metrics, "metrics");
            Objects.requireNonNull(r0, "r0");
            Objects.requireNonNull(spy, "spy");
        }
    }

    /**
     * Everything the report shows.
     *
     * @param ruleId           the entry rule, e.g. {@code R1}
     * @param ruleParameters   the rule's parameters as one text (empty for none)
     * @param dataRange        the whole range of history the run used
     * @param split            the train and test periods
     * @param startEquity      the starting equity of the run
     * @param train            the results of the train period
     * @param test             the results of the test period
     * @param status           the status of D-010 §8, from the test period
     * @param earningsBlackout the simulation's note, {@link Simulation.Result#earningsBlackout()}
     * @param variants         the variants logged for this rule, the current run included (≥ 1)
     */
    public record Input(String ruleId, String ruleParameters, Period dataRange, Split split, BigDecimal startEquity,
                        PeriodResult train, PeriodResult test, RuleStatus status, String earningsBlackout,
                        int variants) {
        public Input {
            Objects.requireNonNull(ruleId, "ruleId");
            Objects.requireNonNull(ruleParameters, "ruleParameters");
            Objects.requireNonNull(dataRange, "dataRange");
            Objects.requireNonNull(split, "split");
            Objects.requireNonNull(startEquity, "startEquity");
            Objects.requireNonNull(train, "train");
            Objects.requireNonNull(test, "test");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(earningsBlackout, "earningsBlackout");
            if (variants < 1) {
                throw new IllegalArgumentException("variants must be at least 1: " + variants);
            }
        }
    }

    /** The report of {@code input} as markdown, ending with a line break. */
    public static String format(Input input) {
        Objects.requireNonNull(input, "input");
        StringBuilder out = new StringBuilder();
        line(out, "# Backtest " + input.ruleId());
        line(out, "");
        line(out, "- Rule: " + input.ruleId());
        line(out, "- Parameters: " + (input.ruleParameters().isEmpty() ? "none" : input.ruleParameters()));
        line(out, "- Data range: " + range(input.dataRange()));
        line(out, "- Train period: " + range(input.split().train()));
        line(out, "- Test period: " + range(input.split().test()));
        line(out, "- Start equity: " + input.startEquity().toPlainString());
        line(out, "- Variants: " + input.variants());
        line(out, "");
        line(out, "## Status");
        line(out, "");
        line(out, "Status: " + input.status().status() + " — " + input.status().reason());
        line(out, "");
        line(out, "## Metrics");
        line(out, "");
        line(out, "| metric | train | test |");
        line(out, "|---|---|---|");
        BacktestMetrics train = input.train().metrics();
        BacktestMetrics test = input.test().metrics();
        Expectancy tr = train.expectancy();
        Expectancy te = test.expectancy();
        row(out, "trades", Integer.toString(tr.n()), Integer.toString(te.n()));
        row(out, "win rate", plain(tr.winRate()), plain(te.winRate()));
        row(out, "average win (R)", plain(tr.avgWin()), plain(te.avgWin()));
        row(out, "average loss (R)", plain(tr.avgLoss()), plain(te.avgLoss()));
        row(out, "E (R)", plain(tr.expectancy()), plain(te.expectancy()));
        row(out, "95 % interval of E (R)", interval(train.expectancyInterval()), interval(test.expectancyInterval()));
        row(out, "max drawdown (R)", plain(train.drawdown().maxDrawdownR()), plain(test.drawdown().maxDrawdownR()));
        row(out, "gross result", plain(train.grossResult()), plain(test.grossResult()));
        row(out, "fees", plain(train.fees()), plain(test.fees()));
        row(out, "fee share of gross", share(train.feeShare()), share(test.feeShare()));
        line(out, "");
        line(out, "## Benchmarks");
        line(out, "");
        line(out, "| benchmark | train | test |");
        line(out, "|---|---|---|");
        row(out, "R0 median E (R), seeds " + Benchmarks.FIRST_SEED + "…" + Benchmarks.LAST_SEED,
                plain(input.train().r0().medianExpectancy()), plain(input.test().r0().medianExpectancy()));
        row(out, input.test().spy().symbol() + " buy-and-hold total return (%)",
                plain(input.train().spy().totalReturnPct()), plain(input.test().spy().totalReturnPct()));
        row(out, input.test().spy().symbol() + " buy-and-hold max drawdown (%)",
                plain(input.train().spy().maxDrawdownPct()), plain(input.test().spy().maxDrawdownPct()));
        line(out, "");
        line(out, "## Notes");
        line(out, "");
        line(out, "- " + capitalize(input.earningsBlackout()));
        line(out, "- " + SURVIVORSHIP);
        line(out, "- " + UNIVERSE);
        return out.toString();
    }

    private static void line(StringBuilder out, String text) {
        out.append(text).append('\n');
    }

    private static void row(StringBuilder out, String name, String train, String test) {
        line(out, "| " + name + " | " + train + " | " + test + " |");
    }

    private static String range(Period period) {
        return period.start() + " … " + period.end();
    }

    private static String plain(BigDecimal value) {
        return value.toPlainString();
    }

    private static String share(Optional<BigDecimal> share) {
        return share.map(BigDecimal::toPlainString).orElse(NONE);
    }

    private static String interval(Optional<Bootstrap.Interval> interval) {
        return interval.map(i -> "[" + fmt(i.lo()) + ", " + fmt(i.hi()) + "]").orElse(NONE);
    }

    private static String fmt(double x) {
        return String.format(Locale.ROOT, "%.4f", x);
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
