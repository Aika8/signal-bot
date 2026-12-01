package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.EntryRule;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SplittableRandom;
import java.util.TreeSet;

/**
 * R0, the control (D-010 §7): every symbol with a bar on the day, in a random order. What a backtest of R0 earns
 * comes from the exits and the risk rules alone.
 *
 * <p>The random stream of a day is built from the seed and the day only, never from earlier calls, so the same seed
 * and day give the same candidates whatever was ranked before. The symbols draw their scores in symbol order, so
 * the order of the input map does not matter either.
 *
 * <p>The seed is not a parameter of the rule (D-010 §8: it does not count as a variant), so {@link #parameters()}
 * is empty and the seed is read from {@link #seed()}.
 */
public final class RandomRule implements EntryRule {

    /** The rule's id in reports and on the command line. */
    public static final String ID = "R0";

    private static final int SCORE_SCALE = 9;
    private static final long SCORE_BOUND = 1_000_000_000L;

    private final long seed;

    /** @param seed the seed of the random order; R0's median over seeds is the benchmark (D-010 §8) */
    public RandomRule(long seed) {
        this.seed = seed;
    }

    /** @return the seed this rule draws with */
    public long seed() {
        return seed;
    }

    @Override
    public String id() {
        return ID;
    }

    /** @return an empty map: R0 has no parameters; the seed is not one (D-010 §8) */
    @Override
    public Map<String, String> parameters() {
        return Map.of();
    }

    /**
     * @return every symbol whose adjusted series has a bar on {@code day}, each with a random score in [0, 1),
     *         highest first, equal scores by symbol; empty when no symbol has a bar on {@code day}
     */
    @Override
    public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(inputs, "inputs");
        SplittableRandom random = new SplittableRandom(streamSeed(seed, day));
        List<Candidate> out = new ArrayList<>();
        for (String symbol : new TreeSet<>(inputs.keySet())) {
            if (!hasBarOn(inputs.get(symbol), day)) {
                continue;
            }
            BigDecimal score = BigDecimal.valueOf(random.nextLong(SCORE_BOUND), SCORE_SCALE);
            out.add(new Candidate(symbol, score, "random draw, seed " + seed));
        }
        out.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
        return List.copyOf(out);
    }

    private static boolean hasBarOn(RuleInput input, LocalDate day) {
        List<DailyBar> bars = input.adjusted().bars();
        return !bars.isEmpty() && bars.get(bars.size() - 1).date().equals(day);
    }

    /** Mixes seed and day so that nearby seeds or days do not give related streams. */
    private static long streamSeed(long seed, LocalDate day) {
        return mix(mix(seed) ^ day.toEpochDay());
    }

    /** The finaliser of SplitMix64. */
    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
