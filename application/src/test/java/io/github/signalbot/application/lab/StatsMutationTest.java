package io.github.signalbot.application.lab;

import org.junit.jupiter.api.Test;

import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SB-717: tests that kill the mutants of {@link SampleStats} and {@link MultipleTesting} the existing tests let
 * survive (docs/backlog/reports/SB-717.md).
 */
class StatsMutationTest {

    // --- SampleStats: the record's own guards (mutants S2, S3, S4) ---

    @Test
    void aNegativeSizeIsRefusedDownToMinusOne() {
        assertThrows(IllegalArgumentException.class, () -> new SampleStats(-1, 0.0, 0.0, OptionalDouble.empty()));
        assertThrows(IllegalArgumentException.class, () -> new SampleStats(-5, 0.0, 0.0, OptionalDouble.empty()));
    }

    @Test
    void aNullTIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SampleStats(2, 1.0, 1.0, null));
    }

    @Test
    void sizeZeroIsAValidRecord() {
        SampleStats s = new SampleStats(0, 0.0, 0.0, OptionalDouble.empty());

        assertEquals(0, s.n());
    }

    // --- SampleStats.of: the null input names the argument (mutant S5) ---

    @Test
    void aNullSampleIsRefusedNamingTheArgument() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> SampleStats.of(null));

        assertEquals("xs", e.getMessage());
    }

    // --- MultipleTesting.requiredAbsT: a bad argument is refused by its own check (mutants M1, M2, M3) ---
    // Without its own check a bad variants or alpha still ends in an IllegalArgumentException, but from
    // inverseNormal ("p must be inside (0, 1)"), which names the wrong argument.

    @Test
    void zeroOrNegativeVariantsAreRefusedNamingVariants() {
        for (int variants : new int[] {0, -1, -10}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> MultipleTesting.requiredAbsT(variants, 0.05));
            assertTrue(e.getMessage().startsWith("variants"), "variants=" + variants + ": " + e.getMessage());
        }
    }

    @Test
    void alphaOutsideTheOpenIntervalIsRefusedNamingAlpha() {
        for (double alpha : new double[] {0.0, -0.05, 1.0, 1.5, Double.NaN}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> MultipleTesting.requiredAbsT(1, alpha));
            assertTrue(e.getMessage().startsWith("alpha"), "alpha=" + alpha + ": " + e.getMessage());
        }
    }

    // --- MultipleTesting.inverseNormal: the region boundaries (mutants M11, M12, M13, M14) ---

    @Test
    void theBoundaryPointsBelongToTheCentralRegionOnBothSides() {
        // The Javadoc's central region [0.02425, 0.97575] is closed. The central formula is odd in q = p - 0.5, so at
        // the two boundary points the results are exact negatives of each other; the tail formula there differs from
        // the central one by about 4.4e-9, so moving either boundary point into its tail breaks the exact symmetry.
        double low = 0.02425;
        double high = 1 - low;

        assertEquals(-MultipleTesting.inverseNormal(high), MultipleTesting.inverseNormal(low), 0.0);
    }

    @Test
    void inverseNormalAccurateToTenNanosAcrossTheRegionBoundaries() {
        // Reference quantiles from Python's statistics.NormalDist().inv_cdf (Wichura's AS 241, about 1e-16).
        // Acklam's approximation stays within 3e-9 of them at these points; a tail formula used inside the central
        // region (or the central one used in a tail) is off by more than 1e-8 at one of them at least.
        double[][] reference = {
            {0.005, -2.5758293035489},
            {0.015, -2.17009037758456},
            {0.02, -2.0537489106318225},
            {0.03, -1.8807936081512509},
            {0.04, -1.7506860712521695},
            {0.045, -1.6953977102721358},
            {0.1, -1.2815515655446008},
            {0.3, -0.5244005127080407},
        };
        for (double[] row : reference) {
            double p = row[0];
            double z = row[1];
            assertEquals(z, MultipleTesting.inverseNormal(p), 1e-8, "p=" + p);
            assertEquals(-z, MultipleTesting.inverseNormal(1 - p), 1e-8, "p=" + (1 - p));
        }
    }
}
