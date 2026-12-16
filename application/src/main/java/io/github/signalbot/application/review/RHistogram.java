package io.github.signalbot.application.review;

import java.math.BigDecimal;
import java.util.List;
import java.util.StringJoiner;

/**
 * Distribution of closed trades in R over five fixed buckets, for the weekly review. Pure; counts only, the R values
 * themselves come from {@link RMultiple}.
 *
 * <p>Buckets, with half-open edges (an edge value belongs to exactly one bucket):
 * <ul>
 *   <li>{@code ≤ −1R}: {@code r ≤ −1} (−1 itself belongs here);</li>
 *   <li>{@code −1R…0}: {@code −1 < r < 0};</li>
 *   <li>{@code 0…+1R}: {@code 0 ≤ r < 1} (0 itself belongs here);</li>
 *   <li>{@code +1R…+2R}: {@code 1 ≤ r < 2} (+1 itself belongs here);</li>
 *   <li>{@code ≥ +2R}: {@code r ≥ 2} (+2 itself belongs here).</li>
 * </ul>
 * Comparisons use {@link BigDecimal#compareTo}, so the scale does not matter ({@code -1.0000} is −1).
 *
 * <p>Text form: one line per bucket, {@code <label> <bar> <count>}, the bar being one {@value #BAR_CHAR} per trade
 * (an empty bar for 0). Empty input gives all counts 0.
 *
 * @param counts trades per bucket, in the order of {@link #LABELS}; five elements
 */
public record RHistogram(List<Integer> counts) {

    /** Bucket labels, lowest first. */
    public static final List<String> LABELS = List.of("≤ −1R", "−1R…0", "0…+1R", "+1R…+2R", "≥ +2R");

    static final String BAR_CHAR = "█";

    private static final BigDecimal MINUS_ONE = BigDecimal.ONE.negate();
    private static final BigDecimal TWO = BigDecimal.valueOf(2);

    public RHistogram {
        if (counts == null || counts.size() != LABELS.size()) {
            throw new IllegalArgumentException("counts must have " + LABELS.size() + " elements");
        }
        counts = List.copyOf(counts);
    }

    /**
     * @param rs results of closed trades in R, not null, no null elements
     * @throws IllegalArgumentException if {@code rs} or an element is null
     */
    public static RHistogram of(List<BigDecimal> rs) {
        if (rs == null) {
            throw new IllegalArgumentException("rs is required");
        }
        int[] c = new int[LABELS.size()];
        for (BigDecimal r : rs) {
            if (r == null) {
                throw new IllegalArgumentException("a result in R is null");
            }
            c[bucket(r)]++;
        }
        return new RHistogram(List.of(c[0], c[1], c[2], c[3], c[4]));
    }

    /** Index into {@link #LABELS} of the bucket holding {@code r}. */
    static int bucket(BigDecimal r) {
        if (r.compareTo(MINUS_ONE) <= 0) {
            return 0;
        }
        if (r.signum() < 0) {
            return 1;
        }
        if (r.compareTo(BigDecimal.ONE) < 0) {
            return 2;
        }
        if (r.compareTo(TWO) < 0) {
            return 3;
        }
        return 4;
    }

    /** The histogram as text, one line per bucket, lines joined by {@code \n}. */
    public String toText() {
        StringJoiner lines = new StringJoiner("\n");
        for (int i = 0; i < LABELS.size(); i++) {
            int n = counts.get(i);
            lines.add(LABELS.get(i) + " " + BAR_CHAR.repeat(n) + " " + n);
        }
        return lines.toString();
    }
}
