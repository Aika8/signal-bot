package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cross-checks {@link Atr#wilder} against an independent {@code double} re-implementation written from the text of
 * D-002 ("ATR(14), Wilder's smoothing, on daily bars"), not from the production code.
 */
class AtrCrossCheckTest {

    private static final int PERIOD = 14;
    private static final long SEED = 20261213L;
    private static final double TOLERANCE = 1e-4;
    private static final LocalDate START = LocalDate.of(2025, 1, 2);

    /**
     * Textbook Wilder ATR: TR_t = max(H−L, |H−C_prev|, |L−C_prev|) for every bar that has a previous close; the
     * first ATR is the plain average of the first {@code n} TRs; afterwards ATR_t = ATR_{t−1} + (TR_t − ATR_{t−1})/n.
     */
    private static double referenceAtr(double[] high, double[] low, double[] close, int n) {
        int count = high.length;
        double[] tr = new double[count - 1];
        for (int t = 1; t < count; t++) {
            double range = high[t] - low[t];
            double up = Math.abs(high[t] - close[t - 1]);
            double down = Math.abs(low[t] - close[t - 1]);
            tr[t - 1] = Math.max(range, Math.max(up, down));
        }
        double atr = 0.0;
        for (int k = 0; k < n; k++) {
            atr += tr[k];
        }
        atr /= n;
        for (int k = n; k < tr.length; k++) {
            atr += (tr[k] - atr) / n;
        }
        return atr;
    }

    private record Series(double[] high, double[] low, double[] close) {

        List<DailyBar> bars(BigDecimal factor) {
            List<DailyBar> out = new ArrayList<>(close.length);
            for (int i = 0; i < close.length; i++) {
                BigDecimal h = cents(high[i]).multiply(factor);
                BigDecimal l = cents(low[i]).multiply(factor);
                BigDecimal c = cents(close[i]).multiply(factor);
                out.add(new DailyBar(START.plusDays(i), l, h, l, c, 1_000L));
            }
            return out;
        }

        private static BigDecimal cents(double value) {
            return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
        }
    }

    /** A random walk with gaps; prices are whole cents so the doubles and the BigDecimals hold the same values. */
    private static Series randomSeries(Random random) {
        int count = 15 + random.nextInt(106); // 15..120 bars
        double[] high = new double[count];
        double[] low = new double[count];
        double[] close = new double[count];
        long previousCloseCents = 500 + random.nextInt(50_000); // 5..505 USD
        for (int i = 0; i < count; i++) {
            long gap = Math.round(previousCloseCents * (random.nextGaussian() * 0.02));
            long base = Math.max(100, previousCloseCents + gap);
            long lowCents = Math.max(50, base - random.nextInt((int) Math.max(1, base / 20)));
            long highCents = base + random.nextInt((int) Math.max(1, base / 20));
            long closeCents = lowCents + (highCents == lowCents ? 0 : random.nextLong(highCents - lowCents + 1));
            high[i] = highCents / 100.0;
            low[i] = lowCents / 100.0;
            close[i] = closeCents / 100.0;
            previousCloseCents = closeCents;
        }
        return new Series(high, low, close);
    }

    @Test
    void matchesIndependentReimplementationOnFiftyRandomSeries() {
        Random random = new Random(SEED);
        for (int s = 0; s < 50; s++) {
            Series series = randomSeries(random);
            double expected = referenceAtr(series.high(), series.low(), series.close(), PERIOD);
            BigDecimal actual = Atr.wilder(series.bars(BigDecimal.ONE), PERIOD).orElseThrow();
            assertEquals(expected, actual.doubleValue(), TOLERANCE,
                    "series " + s + " (" + series.close().length + " bars)");
        }
    }

    @Test
    void constantPriceGivesZero() {
        for (int count : new int[] {15, 40, 120}) {
            double[] flat = new double[count];
            Arrays.fill(flat, 42.17);
            Series series = new Series(flat, flat.clone(), flat.clone());
            BigDecimal actual = Atr.wilder(series.bars(BigDecimal.ONE), PERIOD).orElseThrow();
            assertEquals(0, actual.signum(), "constant series of " + count + " bars gave " + actual);
        }
    }

    @Test
    void scalingPricesByTenScalesAtrByTen() {
        Random random = new Random(SEED + 1);
        BigDecimal ten = BigDecimal.TEN;
        for (int s = 0; s < 50; s++) {
            Series series = randomSeries(random);
            BigDecimal base = Atr.wilder(series.bars(BigDecimal.ONE), PERIOD).orElseThrow();
            BigDecimal scaled = Atr.wilder(series.bars(ten), PERIOD).orElseThrow();
            BigDecimal difference = scaled.subtract(base.multiply(ten)).abs();
            assertTrue(difference.compareTo(BigDecimal.valueOf(TOLERANCE)) <= 0,
                    "series " + s + ": ATR " + base + " ×10 vs scaled ATR " + scaled);
        }
    }
}
