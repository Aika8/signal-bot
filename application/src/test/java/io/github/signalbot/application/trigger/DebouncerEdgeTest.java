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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebouncerEdgeTest {

    private static final Instant T0 = Instant.parse("2026-10-23T15:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(10);
    private static final int THREADS = 16;
    private static final int ROUNDS = 200;

    @Test
    void exactlyOneWindowAfterLastDispatchIsAllowed() {
        Debouncer debouncer = new Debouncer(WINDOW);
        assertTrue(debouncer.tryDispatch("AAPL", T0));
        assertTrue(debouncer.tryDispatch("AAPL", T0.plus(WINDOW)));
    }

    @Test
    void oneNanosecondBeforeTheWindowEndsIsBlocked() {
        Debouncer debouncer = new Debouncer(WINDOW);
        assertTrue(debouncer.tryDispatch("AAPL", T0));
        assertFalse(debouncer.tryDispatch("AAPL", T0.plus(WINDOW).minusNanos(1)));
    }

    @Test
    void blockedCallDoesNotMoveTheWindow() {
        Debouncer debouncer = new Debouncer(WINDOW);
        assertTrue(debouncer.tryDispatch("AAPL", T0));
        assertFalse(debouncer.tryDispatch("AAPL", T0.plus(WINDOW).minusNanos(1)));
        assertTrue(debouncer.tryDispatch("AAPL", T0.plus(WINDOW)));
    }

    @Test
    void nowEarlierThanLastDispatchIsBlockedAndKeepsTheLastDispatch() {
        // Pins current behaviour: a negative elapsed time is "inside the window", so the call is refused
        // and the recorded dispatch stays at T0.
        Debouncer debouncer = new Debouncer(WINDOW);
        assertTrue(debouncer.tryDispatch("AAPL", T0));
        assertFalse(debouncer.tryDispatch("AAPL", T0.minus(Duration.ofHours(1))));
        assertFalse(debouncer.tryDispatch("AAPL", T0.minusNanos(1)));
        assertTrue(debouncer.tryDispatch("AAPL", T0.plus(WINDOW)));
    }

    @Test
    void sixteenThreadsOnOneKeyAtTheSameInstantGetExactlyOneTrue() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                Debouncer debouncer = new Debouncer(WINDOW);
                CountDownLatch ready = new CountDownLatch(THREADS);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Boolean>> results = new ArrayList<>(THREADS);
                for (int t = 0; t < THREADS; t++) {
                    results.add(pool.submit(() -> {
                        ready.countDown();
                        start.await();
                        return debouncer.tryDispatch("AAPL", T0);
                    }));
                }
                assertTrue(ready.await(10, TimeUnit.SECONDS), "threads not ready in round " + round);
                start.countDown();
                int trues = 0;
                for (Future<Boolean> result : results) {
                    if (result.get(10, TimeUnit.SECONDS)) {
                        trues++;
                    }
                }
                assertEquals(1, trues, "round " + round);
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }
}
