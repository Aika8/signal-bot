package io.github.signalbot.application.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MultipleTestingTest {

    @Test
    void bonferroniBarAtFivePercent() {
        assertEquals(1.96, MultipleTesting.requiredAbsT(1, 0.05), 0.01);
        assertEquals(2.24, MultipleTesting.requiredAbsT(2, 0.05), 0.01);
        assertEquals(2.81, MultipleTesting.requiredAbsT(10, 0.05), 0.01);
        assertEquals(3.48, MultipleTesting.requiredAbsT(100, 0.05), 0.01);
    }

    @Test
    void barGrowsWithTheNumberOfVariants() {
        double previous = 0;
        for (int m = 1; m <= 1000; m++) {
            double bar = MultipleTesting.requiredAbsT(m, 0.05);
            assertTrue(bar > previous, "bar for " + m + " variants");
            previous = bar;
        }
    }

    @Test
    void inverseNormalAccurateToOneInAMillion() {
        // Reference quantiles of the standard normal distribution.
        assertEquals(1.959963984540054, MultipleTesting.inverseNormal(0.975), 1e-6);
        assertEquals(3.090232306167814, MultipleTesting.inverseNormal(0.999), 1e-6);
        assertEquals(-1.959963984540054, MultipleTesting.inverseNormal(0.025), 1e-6);
        assertEquals(-3.090232306167814, MultipleTesting.inverseNormal(0.001), 1e-6);
        assertEquals(0.0, MultipleTesting.inverseNormal(0.5), 1e-12);
        assertEquals(1.0, MultipleTesting.inverseNormal(0.8413447460685429), 1e-6);
    }

    @Test
    void inverseNormalIsSymmetricAcrossTheBranches() {
        double[] ps = {1e-6, 0.001, 0.02, 0.02425, 0.03, 0.2, 0.4};
        for (double p : ps) {
            assertEquals(-MultipleTesting.inverseNormal(p), MultipleTesting.inverseNormal(1 - p), 1e-8, "p=" + p);
        }
    }

    @Test
    void refusesInvalidInput() {
        assertThrows(IllegalArgumentException.class, () -> MultipleTesting.inverseNormal(0.0));
        assertThrows(IllegalArgumentException.class, () -> MultipleTesting.inverseNormal(1.0));
        assertThrows(IllegalArgumentException.class, () -> MultipleTesting.inverseNormal(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> MultipleTesting.requiredAbsT(0, 0.05));
        assertThrows(IllegalArgumentException.class, () -> MultipleTesting.requiredAbsT(1, 0.0));
        assertThrows(IllegalArgumentException.class, () -> MultipleTesting.requiredAbsT(1, 1.0));
        assertThrows(IllegalArgumentException.class, () -> MultipleTesting.requiredAbsT(1, Double.NaN));
    }
}
