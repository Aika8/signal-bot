package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.application.risk.Atr;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A 30-bar {@code /v2/stocks/{symbol}/bars?timeframe=1Day} response (synthetic values, real shape: {@code bars}
 * array with t/o/h/l/c/v/n/vw, {@code next_page_token} null) through {@link AlpacaBarsMapper} and {@link Atr}.
 * Prices gap up and down, so every true-range term (high&minus;low, |high&minus;prevClose|, |low&minus;prevClose|)
 * is the largest on some bar.
 */
class AlpacaBarsFixtureTest {

    private static final String FIXTURE = "/alpaca/bars-30-daily.json";
    private static final int PERIOD = 14;

    private final AlpacaBarsMapper mapper = new AlpacaBarsMapper();

    private JsonNode root() throws Exception {
        try (InputStream in = getClass().getResourceAsStream(FIXTURE)) {
            assertNotNull(in, "fixture " + FIXTURE + " missing");
            return new ObjectMapper().readTree(in);
        }
    }

    private List<DailyBar> bars() throws Exception {
        return mapper.toBars("AAA", root());
    }

    @Test
    void fixtureHasAlpacaShapeWithoutNextPage() throws Exception {
        JsonNode root = root();
        assertTrue(root.path("bars").isArray());
        assertTrue(root.has("next_page_token"));
        assertTrue(root.path("next_page_token").isNull());
    }

    @Test
    void mapsThirtyBarsOldestFirst() throws Exception {
        List<DailyBar> bars = bars();

        assertEquals(30, bars.size());
        assertEquals(LocalDate.of(2026, 10, 1), bars.get(0).date());
        assertEquals(LocalDate.of(2026, 11, 11), bars.get(29).date());
        for (int i = 1; i < bars.size(); i++) {
            assertTrue(bars.get(i - 1).date().isBefore(bars.get(i).date()), "not oldest first at " + i);
        }
        DailyBar first = bars.get(0);
        assertEquals(0, first.open().compareTo(new BigDecimal("150.0")));
        assertEquals(0, first.high().compareTo(new BigDecimal("150.4")));
        assertEquals(0, first.low().compareTo(new BigDecimal("148.85")));
        assertEquals(0, first.close().compareTo(new BigDecimal("149.2")));
        assertEquals(1_000_000L, first.volume());
    }

    @Test
    void everyTrueRangeTermIsTheLargestOnSomeBar() throws Exception {
        List<DailyBar> bars = bars();
        boolean highLow = false;
        boolean highGap = false;
        boolean lowGap = false;
        for (int i = 1; i < bars.size(); i++) {
            double prevClose = bars.get(i - 1).close().doubleValue();
            double h = bars.get(i).high().doubleValue();
            double l = bars.get(i).low().doubleValue();
            double hl = h - l;
            double hg = Math.abs(h - prevClose);
            double lg = Math.abs(l - prevClose);
            highLow |= hl > hg && hl > lg;
            highGap |= hg > hl && hg > lg;
            lowGap |= lg > hl && lg > hg;
        }
        assertTrue(highLow, "high-low never the largest");
        assertTrue(highGap, "|high-prevClose| never the largest (no gap up)");
        assertTrue(lowGap, "|low-prevClose| never the largest (no gap down)");
    }

    @Test
    void wilderAtrMatchesIndependentDoubleComputation() throws Exception {
        List<DailyBar> bars = bars();

        Optional<BigDecimal> atr = Atr.wilder(bars, PERIOD);

        assertTrue(atr.isPresent());
        double expected = wilderDouble(bars, PERIOD);
        assertEquals(expected, atr.get().doubleValue(), 1e-4, "ATR(14) was " + atr.get());
    }

    /**
     * ATR from D-002's text, in {@code double}: true range per bar after the first, the first ATR is the mean of
     * the first {@code period} true ranges, then Wilder's smoothing {@code ATR = (ATR × (n − 1) + TR) / n}.
     */
    private static double wilderDouble(List<DailyBar> bars, int n) {
        double[] tr = new double[bars.size() - 1];
        for (int i = 1; i < bars.size(); i++) {
            double prevClose = bars.get(i - 1).close().doubleValue();
            double h = bars.get(i).high().doubleValue();
            double l = bars.get(i).low().doubleValue();
            tr[i - 1] = Math.max(h - l, Math.max(Math.abs(h - prevClose), Math.abs(l - prevClose)));
        }
        double atr = 0;
        for (int i = 0; i < n; i++) {
            atr += tr[i];
        }
        atr /= n;
        for (int i = n; i < tr.length; i++) {
            atr = (atr * (n - 1) + tr[i]) / n;
        }
        return atr;
    }
}
