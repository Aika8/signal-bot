package io.github.signalbot.execution;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LatencyStatsEdgeTest {

    @Test
    void evenPairTruncatesByIntegerDivision() {
        assertEquals(1L, LatencyStats.median(List.of(1L, 2L)));
        assertEquals(1L, LatencyStats.median(List.of(2L, 1L)));
    }

    @Test
    void evenSampleWithOddSumOfMiddleTwoTruncates() {
        // middle two are 100 and 201 -> (301) / 2 = 150
        assertEquals(150L, LatencyStats.median(List.of(400L, 100L, 201L, 50L)));
    }

    @Test
    void singleValueIsItsOwnMedianAndMax() {
        assertEquals(42L, LatencyStats.median(List.of(42L)));
        assertEquals(42L, LatencyStats.max(List.of(42L)));
    }

    @Test
    void duplicatesAreCounted() {
        assertEquals(5L, LatencyStats.median(List.of(5L, 5L, 9L, 1L, 5L)));
    }

    @Test
    void largeOddSampleInReverseOrder() {
        List<Long> v = LongStream.rangeClosed(1, 100_001).boxed().sorted((a, b) -> Long.compare(b, a)).toList();
        assertEquals(50_001L, LatencyStats.median(v));
        assertEquals(100_001L, LatencyStats.max(v));
    }

    @Test
    void largeEvenSampleTruncates() {
        List<Long> v = LongStream.rangeClosed(1, 100_000).boxed().toList();
        // middle two are 50_000 and 50_001 -> 100_001 / 2 = 50_000
        assertEquals(50_000L, LatencyStats.median(v));
        assertEquals(100_000L, LatencyStats.max(v));
    }

    @Test
    void inputListIsNotReordered() {
        List<Long> v = new ArrayList<>(List.of(300L, 100L, 400L, 200L));
        List<Long> before = List.copyOf(v);
        LatencyStats.median(v);
        LatencyStats.max(v);
        assertEquals(before, v);
    }
}
