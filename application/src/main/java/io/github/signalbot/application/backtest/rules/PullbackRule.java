package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.EntryRule;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * R2, pullback in a trend (D-010 §7): a symbol is a candidate on day D when its adjusted close of D is strictly above
 * the simple average of the {@link #TREND_SESSIONS} adjusted closes up to and including D, and the last
 * {@link #DOWN_CLOSES} closes were each strictly lower than the one before ({@code close(D−3) > close(D−2) >
 * close(D−1) > close(D)}). Candidates are ranked by the distance of the close below the highest adjusted high of the
 * {@link #HIGH_SESSIONS} sessions up to and including D, in percent: {@code (high − close) ÷ high × 100}; the deeper
 * pullback first, equal distances by symbol.
 *
 * <p>Only the split-adjusted bars are read (D-010 §4: averages and distances are not level-dependent). A symbol
 * without a bar on D, with fewer than {@code TREND_SESSIONS} sessions up to D, or with a zero 5-session high is not a
 * candidate. The universe filter (D-010 §5) is not part of the rule. The session counts are D-010's starting values
 * (D-005): they change only through a backtest.
 */
public final class PullbackRule implements EntryRule {

    /** Closes the trend average is taken over, D included (D-010 §7 starting value). */
    public static final int TREND_SESSIONS = 100;

    /** Lower closes in a row that end on D (D-010 §7 starting value). */
    public static final int DOWN_CLOSES = 3;

    /** Sessions, D included, whose highest high the pullback is measured from (D-010 §7 starting value). */
    public static final int HIGH_SESSIONS = 5;

    private static final MathContext PRECISION = MathContext.DECIMAL64;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    @Override
    public String id() {
        return "R2";
    }

    @Override
    public Map<String, String> parameters() {
        return Map.of(
                "TREND_SESSIONS", String.valueOf(TREND_SESSIONS),
                "DOWN_CLOSES", String.valueOf(DOWN_CLOSES),
                "HIGH_SESSIONS", String.valueOf(HIGH_SESSIONS));
    }

    @Override
    public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(inputs, "inputs");
        List<Candidate> candidates = new ArrayList<>();
        for (Map.Entry<String, RuleInput> entry : inputs.entrySet()) {
            Candidate candidate = evaluate(entry.getKey(), day, entry.getValue().adjusted().bars());
            if (candidate != null) {
                candidates.add(candidate);
            }
        }
        candidates.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
        return List.copyOf(candidates);
    }

    private static Candidate evaluate(String symbol, LocalDate day, List<DailyBar> bars) {
        int last = bars.size() - 1;
        int needed = Math.max(TREND_SESSIONS, Math.max(DOWN_CLOSES + 1, HIGH_SESSIONS));
        if (bars.size() < needed || !bars.get(last).date().equals(day)) {
            return null; // no bar on D, or too short a history
        }
        for (int i = last - DOWN_CLOSES + 1; i <= last; i++) {
            if (bars.get(i).close().compareTo(bars.get(i - 1).close()) >= 0) {
                return null; // not strictly lower than the close before
            }
        }
        BigDecimal close = bars.get(last).close();
        BigDecimal sum = BigDecimal.ZERO;
        for (DailyBar bar : bars.subList(last - TREND_SESSIONS + 1, last + 1)) {
            sum = sum.add(bar.close());
        }
        BigDecimal average = sum.divide(BigDecimal.valueOf(TREND_SESSIONS), PRECISION);
        if (close.compareTo(average) <= 0) {
            return null; // not above the trend average
        }
        BigDecimal high = bars.get(last).high();
        for (DailyBar bar : bars.subList(last - HIGH_SESSIONS + 1, last + 1)) {
            if (bar.high().compareTo(high) > 0) {
                high = bar.high();
            }
        }
        if (high.signum() == 0) {
            return null; // distance undefined
        }
        BigDecimal distance = high.subtract(close).multiply(HUNDRED).divide(high, PRECISION);
        return new Candidate(symbol, distance, "close " + close.toPlainString() + " > " + TREND_SESSIONS
                + "-session average " + average.toPlainString() + " after " + DOWN_CLOSES + " lower closes; "
                + distance.toPlainString() + " % below the " + HIGH_SESSIONS + "-session high "
                + high.toPlainString());
    }
}
