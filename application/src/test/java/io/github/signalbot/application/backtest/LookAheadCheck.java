package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Test helper for every {@link EntryRule} (D-010 §3): what a rule decides on a day must not change when every bar
 * after that day is replaced.
 *
 * <p>The replacement is done <em>in place</em> in the lists the caller passes (and undone before returning), so a
 * rule that kept a reference to the full lists — instead of reading only its {@link RuleInput}s — sees the new bars
 * and is caught. The lists must therefore be modifiable (e.g. {@link ArrayList}).
 *
 * <p>Replacing keeps the dates, so it cannot catch a rule that peeks at whether a symbol keeps trading after the day
 * (survivorship look-ahead). A second pass therefore removes every bar after the day from the caller's lists (and
 * puts them back before returning): the candidates must not change either, and the rule must not throw.
 */
public final class LookAheadCheck {

    private LookAheadCheck() {
    }

    /**
     * @param rule     the rule under test
     * @param adjusted per symbol, the split-adjusted bars, oldest first, one per date, modifiable
     * @param raw      per symbol (the same symbols), the raw bars, oldest first, one per date, modifiable
     * @param day      the day the rule decides on
     * @param seed     seed of the random bars that replace every bar after {@code day}
     * @throws AssertionError           if the candidates change when the bars after {@code day} are replaced or
     *                                  removed (the message names the symbol and the day), or if two runs on the same
     *                                  bars differ
     * @throws IllegalArgumentException if the symbols of the two maps differ or a list cannot be modified (or, for
     *                                  the removal pass, shortened)
     */
    public static void assertNoLookAhead(EntryRule rule, Map<String, List<DailyBar>> adjusted,
                                         Map<String, List<DailyBar>> raw, LocalDate day, long seed) {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(adjusted, "adjusted");
        Objects.requireNonNull(raw, "raw");
        Objects.requireNonNull(day, "day");
        if (!adjusted.keySet().equals(raw.keySet())) {
            throw new IllegalArgumentException(
                    "adjusted symbols " + new TreeSet<>(adjusted.keySet())
                            + " differ from raw symbols " + new TreeSet<>(raw.keySet()));
        }
        TreeSet<String> symbols = new TreeSet<>(adjusted.keySet());

        List<Candidate> expected = rank(rule, adjusted, raw, day);
        List<Candidate> afterAll = rankWithFutureReplaced(rule, adjusted, raw, day, symbols, seed);
        List<Candidate> again = rankWithFutureReplaced(rule, adjusted, raw, day, symbols, seed);
        if (!afterAll.equals(again)) {
            throw new AssertionError("rule " + rule.id() + " is not deterministic on " + day
                    + ": " + afterAll + " then " + again);
        }

        if (expected.equals(afterAll)) {
            assertNoPeekAtFutureExistence(rule, adjusted, raw, day, symbols, expected);
            return;
        }
        // name the symbol whose future alone changes the result; else the first candidate that differs
        String culprit = null;
        for (String symbol : symbols) {
            List<Candidate> afterOne = rankWithFutureReplaced(rule, adjusted, raw, day, List.of(symbol), seed);
            if (!expected.equals(afterOne)) {
                culprit = symbol;
                break;
            }
        }
        if (culprit == null) {
            culprit = firstDifferingSymbol(expected, afterAll);
        }
        throw new AssertionError("look-ahead in rule " + rule.id() + " on " + day + ": candidates changed when the"
                + " bars of " + culprit + " after " + day + " were replaced; before " + expected
                + ", after " + afterAll);
    }

    /** The second pass: with every bar after {@code day} removed, the candidates must stay {@code expected}. */
    private static void assertNoPeekAtFutureExistence(EntryRule rule, Map<String, List<DailyBar>> adjusted,
                                                      Map<String, List<DailyBar>> raw, LocalDate day,
                                                      TreeSet<String> symbols, List<Candidate> expected) {
        Outcome withoutAll = rankWithFutureRemoved(rule, adjusted, raw, day, symbols);
        if (withoutAll.sameAs(expected)) {
            return;
        }
        // name the symbol whose truncation alone changes the result; else the first candidate that differs
        String culprit = null;
        for (String symbol : symbols) {
            if (!rankWithFutureRemoved(rule, adjusted, raw, day, List.of(symbol)).sameAs(expected)) {
                culprit = symbol;
                break;
            }
        }
        if (culprit == null) {
            culprit = withoutAll.thrown() == null
                    ? firstDifferingSymbol(expected, withoutAll.candidates())
                    : "some symbol";
        }
        throw new AssertionError("look-ahead in rule " + rule.id() + " on " + day + ": candidates changed when the"
                + " bars of " + culprit + " after " + day + " were removed (a peek at whether future bars exist);"
                + " before " + expected + ", after " + withoutAll, withoutAll.thrown());
    }

    private static Outcome rankWithFutureRemoved(EntryRule rule, Map<String, List<DailyBar>> adjusted,
                                                 Map<String, List<DailyBar>> raw, LocalDate day,
                                                 Iterable<String> symbols) {
        List<Removed> undo = new ArrayList<>();
        try {
            for (String symbol : symbols) {
                removeAfter(adjusted.get(symbol), symbol, "adjusted", day, undo);
                removeAfter(raw.get(symbol), symbol, "raw", day, undo);
            }
            try {
                return new Outcome(rank(rule, adjusted, raw, day), null);
            } catch (RuntimeException e) {
                // the bars up to the day are unchanged, so a rule that now fails depended on the future
                return new Outcome(null, e);
            }
        } finally {
            for (int i = undo.size() - 1; i >= 0; i--) {
                Removed r = undo.get(i);
                r.list().addAll(r.from(), r.bars());
            }
        }
    }

    private static void removeAfter(List<DailyBar> bars, String symbol, String series, LocalDate day,
                                    List<Removed> undo) {
        int from = 0;
        while (from < bars.size() && !bars.get(from).date().isAfter(day)) {
            from++;
        }
        if (from == bars.size()) {
            return;
        }
        List<DailyBar> tail = bars.subList(from, bars.size());
        List<DailyBar> removed = List.copyOf(tail);
        try {
            tail.clear();
        } catch (UnsupportedOperationException e) {
            throw new IllegalArgumentException(
                    "the " + series + " bars of " + symbol + " cannot be shortened; pass a modifiable list", e);
        }
        undo.add(new Removed(bars, from, removed));
    }

    private static List<Candidate> rankWithFutureReplaced(EntryRule rule, Map<String, List<DailyBar>> adjusted,
                                                          Map<String, List<DailyBar>> raw, LocalDate day,
                                                          Iterable<String> symbols, long seed) {
        Random random = new Random(seed);
        List<Replaced> undo = new ArrayList<>();
        try {
            for (String symbol : symbols) {
                replaceAfter(adjusted.get(symbol), symbol, "adjusted", day, random, undo);
                replaceAfter(raw.get(symbol), symbol, "raw", day, random, undo);
            }
            return rank(rule, adjusted, raw, day);
        } finally {
            for (int i = undo.size() - 1; i >= 0; i--) {
                Replaced r = undo.get(i);
                r.list().set(r.index(), r.original());
            }
        }
    }

    private static void replaceAfter(List<DailyBar> bars, String symbol, String series, LocalDate day,
                                     Random random, List<Replaced> undo) {
        for (int i = 0; i < bars.size(); i++) {
            DailyBar original = bars.get(i);
            if (!original.date().isAfter(day)) {
                continue;
            }
            try {
                bars.set(i, randomBar(original.date(), random));
            } catch (UnsupportedOperationException e) {
                throw new IllegalArgumentException(
                        "the " + series + " bars of " + symbol + " cannot be modified; pass a modifiable list", e);
            }
            undo.add(new Replaced(bars, i, original));
        }
    }

    /** A valid bar with prices in [1.00, 1100.00] and a random volume; never the same bar twice in practice. */
    private static DailyBar randomBar(LocalDate date, Random random) {
        long lowCents = 100 + random.nextInt(100_000);
        long highCents = lowCents + random.nextInt(10_000);
        long openCents = lowCents + (long) (random.nextDouble() * (highCents - lowCents));
        long closeCents = lowCents + (long) (random.nextDouble() * (highCents - lowCents));
        return new DailyBar(date, cents(openCents), cents(highCents), cents(lowCents), cents(closeCents),
                random.nextInt(100_000_000));
    }

    private static BigDecimal cents(long cents) {
        return BigDecimal.valueOf(cents, 2);
    }

    private static List<Candidate> rank(EntryRule rule, Map<String, List<DailyBar>> adjusted,
                                        Map<String, List<DailyBar>> raw, LocalDate day) {
        Map<String, RuleInput> inputs = new TreeMap<>();
        for (String symbol : adjusted.keySet()) {
            inputs.put(symbol, new RuleInput(
                    new PointInTimeBars(adjusted.get(symbol)).view(day),
                    new PointInTimeBars(raw.get(symbol)).view(day)));
        }
        List<Candidate> candidates = rule.rank(day, inputs);
        return List.copyOf(Objects.requireNonNull(candidates, () -> "rule " + rule.id() + " returned null"));
    }

    private static String firstDifferingSymbol(List<Candidate> before, List<Candidate> after) {
        for (int i = 0; i < Math.max(before.size(), after.size()); i++) {
            Candidate b = i < before.size() ? before.get(i) : null;
            Candidate a = i < after.size() ? after.get(i) : null;
            if (!Objects.equals(a, b)) {
                return (b != null ? b : a).symbol();
            }
        }
        throw new IllegalStateException("lists differ but no element does");
    }

    private record Replaced(List<DailyBar> list, int index, DailyBar original) {
    }

    private record Removed(List<DailyBar> list, int from, List<DailyBar> bars) {
    }

    /** What a rule answered: its candidates, or the exception it threw. */
    private record Outcome(List<Candidate> candidates, RuntimeException thrown) {

        boolean sameAs(List<Candidate> expected) {
            return thrown == null && expected.equals(candidates);
        }

        @Override
        public String toString() {
            return thrown == null ? String.valueOf(candidates) : "threw " + thrown;
        }
    }
}
