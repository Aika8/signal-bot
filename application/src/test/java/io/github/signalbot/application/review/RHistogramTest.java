package io.github.signalbot.application.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RHistogramTest {

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static List<BigDecimal> rs(String... values) {
        return Arrays.stream(values).map(BigDecimal::new).toList();
    }

    @Test
    void emptyInputGivesAllZeros() {
        RHistogram h = RHistogram.of(List.of());
        assertEquals(List.of(0, 0, 0, 0, 0), h.counts());
        assertEquals("≤ −1R  0\n−1R…0  0\n0…+1R  0\n+1R…+2R  0\n≥ +2R  0", h.toText());
    }

    @Test
    void edgesAreHalfOpen() {
        assertEquals(0, RHistogram.bucket(bd("-1")));
        assertEquals(0, RHistogram.bucket(bd("-1.0000")));
        assertEquals(1, RHistogram.bucket(bd("-0.9999")));
        assertEquals(1, RHistogram.bucket(bd("-0.0001")));
        assertEquals(2, RHistogram.bucket(bd("0")));
        assertEquals(2, RHistogram.bucket(bd("0.0000")));
        assertEquals(2, RHistogram.bucket(bd("0.9999")));
        assertEquals(3, RHistogram.bucket(bd("1")));
        assertEquals(3, RHistogram.bucket(bd("1.9999")));
        assertEquals(4, RHistogram.bucket(bd("2")));
        assertEquals(4, RHistogram.bucket(bd("2.0000")));
    }

    @Test
    void farTailsGoToTheOuterBuckets() {
        assertEquals(List.of(1, 0, 0, 0, 1), RHistogram.of(rs("-7.5", "12.25")).counts());
    }

    @Test
    void countsAndBarsPerBucket() {
        RHistogram h = RHistogram.of(rs("-1", "-1.3", "-0.5", "0", "0.4", "0.8", "1", "2", "3.1", "2.0"));
        assertEquals(List.of(2, 1, 3, 1, 3), h.counts());
        assertEquals("≤ −1R ██ 2\n−1R…0 █ 1\n0…+1R ███ 3\n+1R…+2R █ 1\n≥ +2R ███ 3", h.toText());
    }

    @Test
    void rejectsNulls() {
        assertThrows(IllegalArgumentException.class, () -> RHistogram.of(null));
        assertThrows(IllegalArgumentException.class, () -> RHistogram.of(Arrays.asList(BigDecimal.ONE, null)));
    }

    @Test
    void countsMustHaveFiveElements() {
        assertThrows(IllegalArgumentException.class, () -> new RHistogram(List.of(1, 2)));
    }
}
