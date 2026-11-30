package io.github.signalbot.application.lab;

/**
 * The bar a t statistic must clear when several variants of a rule were tried (DECISIONS.md, backtest status):
 * Bonferroni on the normal approximation. With {@code m} variants and a family-wise level {@code alpha}, the required
 * two-sided {@code |t|} is {@code z(1 - alpha / (2 m))}, where {@code z} is the inverse of the standard normal CDF.
 * For {@code alpha = 0.05}: 1.96 for one variant, 2.24 for two, 2.81 for ten, 3.48 for a hundred.
 *
 * <p>The inverse normal uses Peter J. Acklam's rational approximation ("An algorithm for computing the inverse normal
 * cumulative distribution function", 2003): a rational function in the central region {@code [0.02425, 0.97575]} and
 * one in {@code sqrt(-2 ln q)} in each tail, relative error below 1.15e-9 over the whole open interval (0, 1).
 *
 * <p>Pure lab code: no framework, no I/O.
 */
public final class MultipleTesting {

    // Acklam's coefficients, as published.
    private static final double[] A = {
        -3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02,
        1.383577518672690e+02, -3.066479806614716e+01, 2.506628277459239e+00
    };
    private static final double[] B = {
        -5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02,
        6.680131188771972e+01, -1.328068155288572e+01
    };
    private static final double[] C = {
        -7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00,
        -2.549732539343734e+00, 4.374664141464968e+00, 2.938163982698783e+00
    };
    private static final double[] D = {
        7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00, 3.754408661907416e+00
    };
    private static final double P_LOW = 0.02425;
    private static final double P_HIGH = 1 - P_LOW;

    private MultipleTesting() {
    }

    /**
     * The required two-sided {@code |t|} for {@code variants} tried variants at family-wise level {@code alpha}
     * (Bonferroni: each variant is tested at {@code alpha / variants}).
     *
     * @throws IllegalArgumentException if {@code variants < 1} or {@code alpha} is not inside (0, 1)
     */
    public static double requiredAbsT(int variants, double alpha) {
        if (variants < 1) {
            throw new IllegalArgumentException("variants must be at least 1: " + variants);
        }
        if (!(alpha > 0.0 && alpha < 1.0)) {
            throw new IllegalArgumentException("alpha must be inside (0, 1): " + alpha);
        }
        return inverseNormal(1.0 - alpha / (2.0 * variants));
    }

    /**
     * The quantile {@code z} with {@code Phi(z) = p} of the standard normal distribution (Acklam's approximation).
     *
     * @throws IllegalArgumentException if {@code p} is not inside the open interval (0, 1) (including NaN)
     */
    public static double inverseNormal(double p) {
        if (!(p > 0.0 && p < 1.0)) {
            throw new IllegalArgumentException("p must be inside (0, 1): " + p);
        }
        if (p < P_LOW) {
            double q = Math.sqrt(-2 * Math.log(p));
            return tail(q);
        }
        if (p > P_HIGH) {
            double q = Math.sqrt(-2 * Math.log(1 - p));
            return -tail(q);
        }
        double q = p - 0.5;
        double r = q * q;
        return (((((A[0] * r + A[1]) * r + A[2]) * r + A[3]) * r + A[4]) * r + A[5]) * q
                / (((((B[0] * r + B[1]) * r + B[2]) * r + B[3]) * r + B[4]) * r + 1);
    }

    /** The lower-tail branch: negative for the small {@code p} that gave {@code q = sqrt(-2 ln p)}. */
    private static double tail(double q) {
        return (((((C[0] * q + C[1]) * q + C[2]) * q + C[3]) * q + C[4]) * q + C[5])
                / ((((D[0] * q + D[1]) * q + D[2]) * q + D[3]) * q + 1);
    }
}
