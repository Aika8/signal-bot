package io.github.signalbot.application.lab;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AUTO-20261128-3: finite but extreme values never yield an infinite mean or std, or a NaN or infinite t. */
class SampleStatsExtremeTest {

    @Test
    void anOverflowingSumIsRefused() {
        // 1e308 + 1e308 overflows to +inf before -1e308 is added: mean would be inf, t NaN.
        assertThrows(IllegalArgumentException.class, () -> SampleStats.of(new double[] {1e308, 1e308, -1e308}));
    }

    @Test
    void overflowingSquaresAreRefused() {
        // mean 0, but (1e200)^2 overflows: std would be inf and t a meaningless 0.
        assertThrows(IllegalArgumentException.class, () -> SampleStats.of(new double[] {1e200, -1e200}));
    }

    @Test
    void anUnderflowedSpreadIsRefused() {
        // Subnormal deviations square to 0: std would be 0 although the values differ, and t infinite.
        assertThrows(IllegalArgumentException.class, () -> SampleStats.of(new double[] {1e-320, 2e-320}));
    }

    @Test
    void largeButSafeValuesAreStillComputed() {
        SampleStats s = SampleStats.of(new double[] {1e100, 3e100});

        assertEquals(2e100, s.mean(), 1e86);
        assertTrue(Double.isFinite(s.std()) && s.std() > 0);
        assertTrue(Double.isFinite(s.t().getAsDouble()));
    }

    @Test
    void equalExtremeValuesKeepTheirExactMeanAndNoT() {
        SampleStats s = SampleStats.of(new double[] {1e308, 1e308});

        assertEquals(1e308, s.mean());
        assertEquals(0.0, s.std());
        assertTrue(s.t().isEmpty());
    }
    @Test
    void valuesAtTheBoundsAndZeroAreComputed() {
        SampleStats s = SampleStats.of(new double[] {1e120, -1e120, 1e-120, -1e-120, 0.0});

        assertTrue(Double.isFinite(s.mean()));
        assertTrue(Double.isFinite(s.std()) && s.std() > 0);
        assertTrue(Double.isFinite(s.t().getAsDouble()));
    }

    @Test
    void aTinyNonZeroValueBesideOthersIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> SampleStats.of(new double[] {0.0, 1e-150}));
    }

    @Test
    void bootstrapRefusesAnExtremeSampleBeforeAnyDrawForEverySeed() {
        // Review of PR #476: this sample used to pass the precheck and then fail on some resamples only.
        double[] xs = new double[100];
        xs[0] = 9e153;
        xs[1] = -9e153;
        for (long seed = 0; seed < 20; seed++) {
            long s = seed;
            assertThrows(IllegalArgumentException.class, () -> Bootstrap.meanInterval(xs, 0.95, 1000, s));
        }
    }

    @Test
    void everyResampleOfAnAcceptedSampleAtTheBoundsComputes() {
        double[] xs = new double[100];
        Arrays.fill(xs, 0.0);
        xs[0] = 1e120;
        xs[1] = -1e120;
        xs[2] = 1e-120;
        xs[3] = Math.nextUp(1e-120);
        SampleStats.of(xs);
        for (long seed = 0; seed < 20; seed++) {
            Bootstrap.Interval interval = Bootstrap.meanInterval(xs, 0.95, 1000, seed);
            assertTrue(Double.isFinite(interval.lo()) && Double.isFinite(interval.hi()));
        }
    }

    @Test
    void closeValuesAtTheUpperBoundKeepAFiniteT() {
        SampleStats s = SampleStats.of(new double[] {1e120, Math.nextDown(1e120), 1e120});

        assertTrue(s.std() > 0);
        assertTrue(Double.isFinite(s.t().getAsDouble()));
    }
}
