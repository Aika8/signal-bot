package io.github.signalbot.application.lab;

import java.util.OptionalDouble;

/**
 * Summary statistics of a sample (e.g. per-trade returns in R): size, mean, sample standard deviation (n - 1 in the
 * denominator) and the one-sample t statistic of the mean against zero, {@code t = mean / (std / sqrt(n))}.
 *
 * <p>The t statistic is empty when it is not defined: fewer than two values, or no spread (all values equal). With
 * no values the mean and std are 0; with one value the mean is that value and the std is 0. NaN or infinite values
 * are refused (they would silently poison every figure). So are samples whose values differ while one of them is
 * neither 0 nor within {@code [1e-120, 1e120]} in absolute value: at such magnitudes the sum or the squares can
 * overflow (mean or std infinite) or the spread can underflow to a std of 0 (t infinite). The bound is per value,
 * so every draw from an accepted sample (as in {@link Bootstrap}) is accepted too and never fails half-way.
 * Samples whose values are all equal skip the bound: their mean is the value itself and nothing is summed.
 *
 * <p>Pure lab code: no framework, no I/O.
 */
public record SampleStats(int n, double mean, double std, OptionalDouble t) {

    /** Smallest non-zero absolute value accepted in a sample whose values differ. */
    static final double MIN_MAGNITUDE = 1e-120;

    /** Largest absolute value accepted in a sample whose values differ. */
    static final double MAX_MAGNITUDE = 1e120;

    public SampleStats {
        if (n < 0) {
            throw new IllegalArgumentException("n must not be negative: " + n);
        }
        if (t == null) {
            throw new IllegalArgumentException("t must not be null (use OptionalDouble.empty())");
        }
    }

    /**
     * Computes the statistics of {@code xs} (two-pass: mean first, then the squared deviations from it).
     *
     * @throws NullPointerException     if {@code xs} is null
     * @throws IllegalArgumentException if a value is NaN or infinite, or the values differ and one of them is neither
     *                                  0 nor within {@code [1e-120, 1e120]} in absolute value
     */
    public static SampleStats of(double[] xs) {
        if (xs == null) {
            throw new NullPointerException("xs");
        }
        for (int i = 0; i < xs.length; i++) {
            if (!Double.isFinite(xs[i])) {
                throw new IllegalArgumentException("value " + i + " is not finite: " + xs[i]);
            }
        }
        int n = xs.length;
        if (n == 0) {
            return new SampleStats(0, 0.0, 0.0, OptionalDouble.empty());
        }
        if (n < 2 || allEqual(xs)) {
            // All equal: report the value itself as the mean (sum / n can be off by an ulp) and an exact zero spread.
            return new SampleStats(n, xs[0], 0.0, OptionalDouble.empty());
        }
        for (int i = 0; i < n; i++) {
            double a = Math.abs(xs[i]);
            if (a != 0.0 && !(a >= MIN_MAGNITUDE && a <= MAX_MAGNITUDE)) {
                throw new IllegalArgumentException("value " + i + " is outside the computable range (0 or 1e-120 to"
                        + " 1e120 in absolute value): " + xs[i]);
            }
        }
        double sum = 0.0;
        for (double x : xs) {
            sum += x;
        }
        double mean = sum / n;
        double squares = 0.0;
        for (double x : xs) {
            double d = x - mean;
            squares += d * d;
        }
        double std = Math.sqrt(squares / (n - 1));
        double t = mean / (std / Math.sqrt(n));
        // Safety net: unreachable for values within the bound above (sums stay far from overflow, a spread between
        // two such distinct values stays a normal double), kept so no figure can ever come out non-finite.
        if (!Double.isFinite(mean) || !Double.isFinite(std) || std == 0.0 || !Double.isFinite(t)) {
            throw new IllegalArgumentException("values too extreme for finite statistics: mean=" + mean
                    + ", std=" + std + ", t=" + t);
        }
        return new SampleStats(n, mean, std, OptionalDouble.of(t));
    }

    /** Zero spread is decided on the values, not on a computed std that rounding may leave at 1e-17. */
    private static boolean allEqual(double[] xs) {
        for (double x : xs) {
            if (x != xs[0]) {
                return false;
            }
        }
        return true;
    }
}
