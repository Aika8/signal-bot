package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.EntryRule;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.application.screen.ScreenRule;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * R3, the screener's PASS rule as an entry rule (D-010 §7). Every number comes from {@link ScreenRule}; this class
 * only picks the bars it is given (D-010 §4):
 * <ul>
 *   <li>ATR% over the last {@link ScreenRule#BARS} <b>adjusted</b> bars up to the day (scale-free);</li>
 *   <li>ADV in shares over the last {@link ScreenRule#BARS} <b>raw</b> bars up to the day;</li>
 *   <li>price = the <b>raw</b> close of the day.</li>
 * </ul>
 * A symbol that passes {@link ScreenRule#pass} is a candidate, ranked by ATR% closest to {@link #TARGET_ATR_PERCENT}
 * (score = −|ATR% − 3|, so higher is better), equal scores by symbol.
 *
 * <p>A symbol is skipped (no candidate, no error) when either series has no bar on the day, or when the adjusted
 * history is too short for an ATR (as {@link ScreenRule#atrPercent(List)} reports it).
 */
public final class ScreenPassRule implements EntryRule {

    /** The rule's id in reports and on the command line. */
    public static final String ID = "R3";

    /** The ATR% the ranking prefers: the middle of the screener's [2, 4] band. */
    public static final BigDecimal TARGET_ATR_PERCENT = new BigDecimal("3.00");

    private final BigDecimal maxPrice;

    /**
     * @param maxPrice the screener's maximum raw price of the day, inclusive
     * @throws IllegalArgumentException if {@code maxPrice} is null or not positive
     */
    public ScreenPassRule(BigDecimal maxPrice) {
        if (maxPrice == null || maxPrice.signum() <= 0) {
            throw new IllegalArgumentException("maxPrice must be positive, was " + maxPrice);
        }
        this.maxPrice = maxPrice;
    }

    @Override
    public String id() {
        return ID;
    }

    /** @return {@code maxPrice}, the one parameter; the screener's constants live in {@link ScreenRule} */
    @Override
    public Map<String, String> parameters() {
        return Map.of("maxPrice", maxPrice.toPlainString());
    }

    @Override
    public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(inputs, "inputs");
        List<Candidate> out = new ArrayList<>();
        for (String symbol : new TreeSet<>(inputs.keySet())) {
            RuleInput input = inputs.get(symbol);
            List<DailyBar> adjusted = lastBars(input.adjusted().bars());
            List<DailyBar> raw = lastBars(input.raw().bars());
            if (!endsOn(adjusted, day) || !endsOn(raw, day)) {
                continue;
            }
            BigDecimal atrPercent;
            try {
                atrPercent = ScreenRule.atrPercent(adjusted);
            } catch (IllegalStateException tooShort) {
                continue;   // "no ATR (n bars)": not enough history yet
            }
            BigDecimal adv = ScreenRule.advMillions(raw);
            BigDecimal price = raw.get(raw.size() - 1).close();
            if (!ScreenRule.pass(price, adv, atrPercent, maxPrice)) {
                continue;
            }
            BigDecimal score = atrPercent.subtract(TARGET_ATR_PERCENT).abs().negate();
            out.add(new Candidate(symbol, score, "ATR% " + atrPercent.toPlainString() + ", ADV "
                    + adv.toPlainString() + " M, price " + price.toPlainString()));
        }
        out.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
        return List.copyOf(out);
    }

    private static List<DailyBar> lastBars(List<DailyBar> bars) {
        return bars.subList(Math.max(0, bars.size() - ScreenRule.BARS), bars.size());
    }

    private static boolean endsOn(List<DailyBar> bars, LocalDate day) {
        return !bars.isEmpty() && bars.get(bars.size() - 1).date().equals(day);
    }
}
