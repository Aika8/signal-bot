package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * "Top N of a rule on a day" (D-010 §2): the one place the backtest, the screener and the live watchlist rank the
 * market universe with an {@link EntryRule}.
 *
 * <p>Order of work on day D: every universe member first goes through {@link LiquidityFilter} on its raw series as
 * of D; only the members that pass get a {@link RuleInput} (adjusted and raw views as of D, so the rule cannot see a
 * later bar); the rule ranks them; the first {@code n} candidates are returned. A member that fails liquidity — or
 * has no raw series at all, i.e. no bar on D — never reaches the rule.
 */
public final class Ranking {

    private Ranking() {
    }

    /**
     * @param rule     the entry rule that ranks
     * @param members  the universe members of {@code day} ({@link io.github.signalbot.domain.port.MarketUniverse})
     * @param adjusted per symbol, the split-adjusted bars; may hold symbols that are not members
     * @param raw      per symbol, the raw (unadjusted) bars; may hold symbols that are not members
     * @param day      the day decided on, on its close
     * @param n        the most candidates to return, at least 1
     * @return at most {@code n} candidates in the rule's order, best first; empty when no member passes or the rule
     *         finds nothing
     * @throws IllegalArgumentException if {@code n} ≤ 0, or a member that passes liquidity has no adjusted series
     * @throws IllegalStateException    if the rule returns a symbol it was not given
     */
    public static List<Candidate> top(EntryRule rule, Collection<String> members,
                                      Map<String, PointInTimeBars> adjusted, Map<String, PointInTimeBars> raw,
                                      LocalDate day, int n) {
        return top(rule, members, adjusted, raw, day, n, LiquidityFilter::passes);
    }

    /**
     * {@link #top(EntryRule, Collection, Map, Map, LocalDate, int)} with another liquidity test than
     * {@link LiquidityFilter#passes}, so a backtest can ask how a rule does on a wider market.
     *
     * @param liquidity the test on a member's raw bars as of {@code day}; it cannot see a later bar
     */
    public static List<Candidate> top(EntryRule rule, Collection<String> members,
                                      Map<String, PointInTimeBars> adjusted, Map<String, PointInTimeBars> raw,
                                      LocalDate day, int n, Predicate<PointInTimeBars.BarView> liquidity) {
        Objects.requireNonNull(liquidity, "liquidity");
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(members, "members");
        Objects.requireNonNull(adjusted, "adjusted");
        Objects.requireNonNull(raw, "raw");
        Objects.requireNonNull(day, "day");
        if (n <= 0) {
            throw new IllegalArgumentException("n must be at least 1, was " + n);
        }

        Map<String, RuleInput> inputs = new TreeMap<>();
        for (String symbol : members) {
            PointInTimeBars rawBars = raw.get(symbol);
            if (rawBars == null) {
                continue; // no raw series: no bar on D, not in the universe that day (D-010 §5)
            }
            PointInTimeBars.BarView rawView = rawBars.view(day);
            if (!liquidity.test(rawView)) {
                continue;
            }
            PointInTimeBars adjustedBars = adjusted.get(symbol);
            if (adjustedBars == null) {
                throw new IllegalArgumentException(
                        symbol + " passes liquidity on " + day + " but has no adjusted series");
            }
            inputs.put(symbol, new RuleInput(adjustedBars.view(day), rawView));
        }
        if (inputs.isEmpty()) {
            return List.of();
        }

        List<Candidate> ranked = rule.rank(day, Map.copyOf(inputs));
        Objects.requireNonNull(ranked, "rule " + rule.id() + " returned null");
        for (Candidate candidate : ranked) {
            if (!inputs.containsKey(candidate.symbol())) {
                throw new IllegalStateException("rule " + rule.id() + " returned " + candidate.symbol()
                        + " on " + day + ", which it was not given");
            }
        }
        return List.copyOf(ranked.subList(0, Math.min(n, ranked.size())));
    }
}
