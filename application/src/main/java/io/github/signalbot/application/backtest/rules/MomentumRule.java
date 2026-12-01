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
 * R1, momentum breakout (D-010 §7): a symbol is a candidate on day D when its adjusted close of D is strictly above
 * the highest adjusted high of the {@link #BREAKOUT_SESSIONS} sessions before D; candidates are ranked by the
 * {@link #RANK_SESSIONS}-session return {@code close(D) ÷ close(D − 60 sessions) − 1}, best first, equal returns by
 * symbol.
 *
 * <p>Only the split-adjusted bars are read (D-010 §4: returns and highs are not level-dependent). A symbol without a
 * bar on D, with fewer than {@code RANK_SESSIONS + 1} sessions up to D, or with a zero close 60 sessions back is not
 * a candidate. The universe filter (D-010 §5) is not part of the rule. The session counts are D-010's starting
 * values (D-005): they change only through a backtest.
 */
public final class MomentumRule implements EntryRule {

    /** Sessions before D whose highest high the close of D must exceed (D-010 §7 starting value). */
    public static final int BREAKOUT_SESSIONS = 20;

    /** Sessions the ranking return is taken over (D-010 §7 starting value). */
    public static final int RANK_SESSIONS = 60;

    private static final MathContext PRECISION = MathContext.DECIMAL64;

    @Override
    public String id() {
        return "R1";
    }

    @Override
    public Map<String, String> parameters() {
        return Map.of(
                "BREAKOUT_SESSIONS", String.valueOf(BREAKOUT_SESSIONS),
                "RANK_SESSIONS", String.valueOf(RANK_SESSIONS));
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
        if (last < RANK_SESSIONS || !bars.get(last).date().equals(day)) {
            return null; // no bar on D, or fewer than RANK_SESSIONS + 1 sessions up to D
        }
        BigDecimal close = bars.get(last).close();
        BigDecimal highest = bars.get(last - BREAKOUT_SESSIONS).high();
        for (DailyBar bar : bars.subList(last - BREAKOUT_SESSIONS, last)) {
            if (bar.high().compareTo(highest) > 0) {
                highest = bar.high();
            }
        }
        if (close.compareTo(highest) <= 0) {
            return null; // equal is not a breakout
        }
        BigDecimal base = bars.get(last - RANK_SESSIONS).close();
        if (base.signum() == 0) {
            return null; // return undefined
        }
        BigDecimal ret = close.divide(base, PRECISION).subtract(BigDecimal.ONE, PRECISION);
        return new Candidate(symbol, ret, "close " + close.toPlainString() + " > " + BREAKOUT_SESSIONS
                + "-session high " + highest.toPlainString() + "; " + RANK_SESSIONS + "-session return "
                + ret.toPlainString());
    }
}
