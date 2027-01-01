package io.github.signalbot.scan;

import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.signalbot.domain.port.SourceFailureException;

/** The scan's share of the Finnhub plan: it waits for the limiter it shares with the live polling. */
final class FinnhubPermits {

    /** Attempts of 5 seconds each (the shared limiter's wait): two minutes, twice its refresh period. */
    private static final int ATTEMPTS = 24;

    private FinnhubPermits() {
    }

    /** Takes one permit of the shared {@code finnhub} limiter, waiting up to two minutes for it. */
    static void await(RateLimiterRegistry limiters, String source) {
        RateLimiter shared = limiters.rateLimiter("finnhub");
        for (int i = 0; i < ATTEMPTS; i++) {
            if (shared.acquirePermission()) {
                return;
            }
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }
        throw new SourceFailureException(source, "no free Finnhub call for two minutes");
    }
}
