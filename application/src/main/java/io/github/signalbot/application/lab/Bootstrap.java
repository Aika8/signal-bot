package io.github.signalbot.application.lab;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Random;

/**
 * Percentile bootstrap interval of the mean of a sample (e.g. per-trade returns in R).
 *
 * <p>The sample is resampled {@code resamples} times with replacement (same size as the sample), the mean of each
 * resample is taken with {@link SampleStats}, the means are sorted and the interval is read off by nearest rank:
 * {@code lo = means[floor(B · α/2)]}, {@code hi = means[ceil(B · (1 − α/2)) − 1]} with {@code α = 1 − confidence},
 * both indices clamped to {@code [0, B − 1]}. The lower index is computed in exact decimal arithmetic on the
 * confidence's shortest decimal form (so {@code 1 − 0.9} is {@code 0.1}, not {@code 0.09999999999999998}), and since
 * {@code ceil(B − x) = B − floor(x)} the upper index is exactly {@code B − 1 − lo}.
 *
 * <p>Reproducible: the draws come from {@link java.util.Random} seeded with {@code seed}, whose algorithm the JDK
 * specifies, so the same sample, confidence, resamples and seed give the same interval on every run and JDK.
 *
 * <p>Pure lab code: no framework, no I/O.
 */
public final class Bootstrap {

    /** A closed interval {@code [lo, hi]} with {@code lo <= hi}. */
    public record Interval(double lo, double hi) {

        public Interval {
            if (!(lo <= hi)) {
                throw new IllegalArgumentException("lo must not exceed hi: " + lo + " > " + hi);
            }
        }

        public double width() {
            return hi - lo;
        }

        public boolean contains(double x) {
            return lo <= x && x <= hi;
        }
    }

    private Bootstrap() {
    }

    /**
     * Percentile bootstrap interval of the mean of {@code xs}.
     *
     * @param xs         the sample; at least one value, all finite
     * @param confidence the coverage, strictly between 0 and 1 (e.g. 0.95)
     * @param resamples  the number of resamples, at least 1
     * @param seed       the seed of the random draws
     * @throws NullPointerException     if {@code xs} is null
     * @throws IllegalArgumentException if {@code xs} is empty or holds a NaN or infinite value, or {@code confidence}
     *                                  or {@code resamples} is out of range
     */
    public static Interval meanInterval(double[] xs, double confidence, int resamples, long seed) {
        if (xs == null) {
            throw new NullPointerException("xs");
        }
        if (xs.length == 0) {
            throw new IllegalArgumentException("the sample must not be empty");
        }
        if (!(confidence > 0.0 && confidence < 1.0)) {
            throw new IllegalArgumentException("confidence must be strictly between 0 and 1: " + confidence);
        }
        if (resamples < 1) {
            throw new IllegalArgumentException("resamples must be at least 1: " + resamples);
        }
        SampleStats.of(xs); // refuses NaN and infinite values before any work

        int n = xs.length;
        Random random = new Random(seed);
        double[] resample = new double[n];
        double[] means = new double[resamples];
        for (int b = 0; b < resamples; b++) {
            for (int i = 0; i < n; i++) {
                resample[i] = xs[random.nextInt(n)];
            }
            means[b] = SampleStats.of(resample).mean();
        }
        Arrays.sort(means);

        int[] ranks = rankIndices(resamples, confidence);
        return new Interval(means[ranks[0]], means[ranks[1]]);
    }

    /**
     * The nearest-rank indices {@code {lo, hi}} into the {@code resamples} sorted means, as stated in the class
     * Javadoc: {@code lo = floor(B · α/2)} computed exactly with {@link BigDecimal}, {@code hi = B − 1 − lo} (equal to
     * {@code ceil(B · (1 − α/2)) − 1}), both clamped to {@code [0, B − 1]}. Arguments are assumed already validated.
     */
    static int[] rankIndices(int resamples, double confidence) {
        BigDecimal halfAlpha = BigDecimal.ONE.subtract(BigDecimal.valueOf(confidence))
                .divide(BigDecimal.valueOf(2));
        int lo = BigDecimal.valueOf(resamples).multiply(halfAlpha).setScale(0, RoundingMode.FLOOR).intValueExact();
        int loIndex = clamp(lo, resamples);
        int hiIndex = clamp(resamples - 1 - lo, resamples);
        return new int[] {loIndex, hiIndex};
    }

    private static int clamp(int index, int size) {
        return Math.max(0, Math.min(size - 1, index));
    }
}
