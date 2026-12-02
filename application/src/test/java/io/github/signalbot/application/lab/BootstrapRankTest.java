package io.github.signalbot.application.lab;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.junit.jupiter.api.Test;

/**
 * The nearest-rank indices of {@link Bootstrap}'s interval follow the class Javadoc exactly, with no floating-point
 * rounding in {@code α = 1 − confidence} (issue #90).
 */
class BootstrapRankTest {

    private static final String[] CONFIDENCES = {"0.8", "0.9", "0.95", "0.99"};

    @Test
    void thousandResamplesAtNinetyPercentReadRanksFiftyAndNineHundredFortyNine() {
        assertArrayEquals(new int[] {50, 949}, Bootstrap.rankIndices(1000, 0.90));
    }

    @Test
    void indicesMatchTheExactDecimalFormulaOverTheWholeGrid() {
        for (String c : CONFIDENCES) {
            BigDecimal confidence = new BigDecimal(c);
            BigDecimal alpha = BigDecimal.ONE.subtract(confidence);
            BigDecimal halfAlpha = alpha.divide(BigDecimal.valueOf(2));
            BigDecimal upperQuantile = BigDecimal.ONE.subtract(halfAlpha);
            for (int b = 1; b <= 5000; b++) {
                BigDecimal bb = BigDecimal.valueOf(b);
                int expectedLo = clamp(bb.multiply(halfAlpha).setScale(0, RoundingMode.FLOOR).intValueExact(), b);
                int expectedHi = clamp(bb.multiply(upperQuantile).setScale(0, RoundingMode.CEILING).intValueExact() - 1, b);

                int[] actual = Bootstrap.rankIndices(b, Double.parseDouble(c));

                assertEquals(expectedLo, actual[0], "lo, B=" + b + ", confidence=" + c);
                assertEquals(expectedHi, actual[1], "hi, B=" + b + ", confidence=" + c);
                assertEquals(b - 1 - actual[1], actual[0], "lo = B - 1 - hi, B=" + b + ", confidence=" + c);
            }
        }
    }

    private static int clamp(int index, int size) {
        return Math.max(0, Math.min(size - 1, index));
    }
}
