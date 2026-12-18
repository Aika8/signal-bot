package io.github.signalbot.application.lab;

import org.junit.jupiter.api.Test;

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
}
