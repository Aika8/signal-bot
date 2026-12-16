package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kills the mutants of {@link Debouncer} that the other Debouncer tests let survive (SB-702). */
class DebouncerMutationTest {

    private static final Instant T0 = Instant.parse("2026-10-23T15:00:00Z");

    @Test
    void theWindowRestartsAtEveryAllowedDispatch() {
        // Kills "record only the first dispatch" (putIfAbsent, or keeping the old instant).
        Debouncer debouncer = new Debouncer(Duration.ofMinutes(10));
        assertTrue(debouncer.tryDispatch("AAPL", T0));
        assertTrue(debouncer.tryDispatch("AAPL", T0.plus(Duration.ofMinutes(10))));
        assertFalse(debouncer.tryDispatch("AAPL", T0.plus(Duration.ofMinutes(15))));
        assertTrue(debouncer.tryDispatch("AAPL", T0.plus(Duration.ofMinutes(20))));
    }

    @Test
    void aShortWindowIsUsedAsGiven() {
        // Every other test uses 10 minutes; kills a window replaced by a constant.
        Debouncer debouncer = new Debouncer(Duration.ofMinutes(1));
        assertTrue(debouncer.tryDispatch("AAPL", T0));
        assertFalse(debouncer.tryDispatch("AAPL", T0.plusSeconds(59)));
        assertTrue(debouncer.tryDispatch("AAPL", T0.plusSeconds(60)));
    }

    @Test
    void aLongWindowIsUsedAsGiven() {
        Debouncer debouncer = new Debouncer(Duration.ofMinutes(30));
        assertTrue(debouncer.tryDispatch("AAPL", T0));
        assertFalse(debouncer.tryDispatch("AAPL", T0.plus(Duration.ofMinutes(29))));
        assertTrue(debouncer.tryDispatch("AAPL", T0.plus(Duration.ofMinutes(30))));
    }

    @Test
    void aMissingWindowFailsWithTheExplicitMessage() {
        // Without the explicit null check the JDK's helpful NPE message also names "window" and "null",
        // so only the exact message tells the two apart.
        NullPointerException e = assertThrows(NullPointerException.class, () -> new Debouncer(null));
        assertEquals("window must not be null", e.getMessage());
    }

    @Test
    void manyKeysRacedByManyThreadsEachGetExactlyOneDispatch() throws Exception {
        // Kills dropping `synchronized`: get-then-put on the map alone lets two threads both see no last
        // dispatch. Many fresh keys walked in the same order by every thread make that overlap likely.
        int threads = Math.max(4, Runtime.getRuntime().availableProcessors());
        int keys = 200_000;
        Debouncer debouncer = new Debouncer(Duration.ofMinutes(10));
        AtomicIntegerArray allowed = new AtomicIntegerArray(keys);
        String[] names = new String[keys];
        for (int k = 0; k < keys; k++) {
            names[k] = "S" + k;
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> done = new ArrayList<>(threads);
            for (int t = 0; t < threads; t++) {
                done.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    for (int k = 0; k < keys; k++) {
                        if (debouncer.tryDispatch(names[k], T0)) {
                            allowed.incrementAndGet(k);
                        }
                    }
                    return null;
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> f : done) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        for (int k = 0; k < keys; k++) {
            assertEquals(1, allowed.get(k), "key " + names[k]);
        }
    }
}
