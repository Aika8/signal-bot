package io.github.signalbot.application.lab;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SB-505: percentile bootstrap interval of the mean with a fixed seed. */
class BootstrapTest {

    private static double[] normalDraws(int n, long seed) {
        Random random = new Random(seed);
        double[] xs = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = 0.3 + 1.5 * random.nextGaussian();
        }
        return xs;
    }

    @Test
    void theSameSeedGivesTheSameIntervalTwice() {
        double[] xs = normalDraws(50, 7L);

        Bootstrap.Interval first = Bootstrap.meanInterval(xs, 0.95, 1000, 42L);
        Bootstrap.Interval second = Bootstrap.meanInterval(xs, 0.95, 1000, 42L);

        assertEquals(first, second);
    }

    @Test
    void anotherSeedGivesAnotherInterval() {
        double[] xs = normalDraws(50, 7L);

        assertNotEquals(Bootstrap.meanInterval(xs, 0.95, 1000, 42L), Bootstrap.meanInterval(xs, 0.95, 1000, 43L));
    }

    @Test
    void aConstantSampleGivesAZeroWidthIntervalAtThatValue() {
        double[] xs = {0.1, 0.1, 0.1, 0.1, 0.1, 0.1, 0.1};

        Bootstrap.Interval interval = Bootstrap.meanInterval(xs, 0.95, 500, 1L);

        assertEquals(0.1, interval.lo());
        assertEquals(0.1, interval.hi());
        assertEquals(0.0, interval.width());
    }

    @Test
    void theIntervalOf200NormalDrawsContainsTheMeanAndHasTheNormalWidth() {
        int n = 200;
        double[] xs = normalDraws(n, 2026L);
        SampleStats stats = SampleStats.of(xs);

        Bootstrap.Interval interval = Bootstrap.meanInterval(xs, 0.95, 2000, 99L);

        assertTrue(interval.contains(stats.mean()), interval + " should contain " + stats.mean());
        double expected = 2 * 1.96 * stats.std() / Math.sqrt(n);
        double ratio = interval.width() / expected;
        assertTrue(ratio > 0.8 && ratio < 1.2, "width " + interval.width() + " vs " + expected + " (ratio " + ratio + ")");
    }

    @Test
    void aWiderConfidenceGivesAnIntervalThatHoldsTheNarrowerOne() {
        double[] xs = normalDraws(100, 3L);

        Bootstrap.Interval ninety = Bootstrap.meanInterval(xs, 0.90, 1000, 5L);
        Bootstrap.Interval ninetyNine = Bootstrap.meanInterval(xs, 0.99, 1000, 5L);

        assertTrue(ninetyNine.lo() <= ninety.lo() && ninety.hi() <= ninetyNine.hi());
    }

    /**
     * Pins which percentiles a confidence maps to. For the sample {0, 1} a resample mean is 0, 0.5 or 1 with
     * probability 1/4, 1/2, 1/4, so its distribution function steps at 0.25 and 0.75. With 100 000 resamples the
     * share of each value is within about 0.005 of its probability, so the tails α/2 (and not α or α/4) decide the
     * result: 0.52 → tails 0.24 / 0.76 just outside the steps → [0, 1]; 0.40 → tails 0.30 / 0.70 → [0.5, 0.5].
     * Using α instead of α/2, α/4, or an index shifted by B/50 lands on the other side of a step.
     */
    @Test
    void theConfidenceMapsToTheTailsHalfAlphaOnEachSide() {
        double[] xs = {0.0, 1.0};

        assertEquals(new Bootstrap.Interval(0.0, 1.0), Bootstrap.meanInterval(xs, 0.52, 100_000, 11L));
        assertEquals(new Bootstrap.Interval(0.5, 0.5), Bootstrap.meanInterval(xs, 0.40, 100_000, 11L));
    }

    @Test
    void oneValueGivesThatValue() {
        Bootstrap.Interval interval = Bootstrap.meanInterval(new double[] {-1.25}, 0.95, 10, 0L);

        assertEquals(new Bootstrap.Interval(-1.25, -1.25), interval);
    }

    @Test
    void badInputIsRefused() {
        double[] xs = {1, 2, 3};

        assertThrows(NullPointerException.class, () -> Bootstrap.meanInterval(null, 0.95, 100, 1L));
        assertThrows(IllegalArgumentException.class, () -> Bootstrap.meanInterval(new double[0], 0.95, 100, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> Bootstrap.meanInterval(new double[] {1, Double.NaN}, 0.95, 100, 1L));
        assertThrows(IllegalArgumentException.class,
                () -> Bootstrap.meanInterval(new double[] {1, Double.POSITIVE_INFINITY}, 0.95, 100, 1L));
        assertThrows(IllegalArgumentException.class, () -> Bootstrap.meanInterval(xs, 0.0, 100, 1L));
        assertThrows(IllegalArgumentException.class, () -> Bootstrap.meanInterval(xs, 1.0, 100, 1L));
        assertThrows(IllegalArgumentException.class, () -> Bootstrap.meanInterval(xs, Double.NaN, 100, 1L));
        assertThrows(IllegalArgumentException.class, () -> Bootstrap.meanInterval(xs, 0.95, 0, 1L));
    }
}
