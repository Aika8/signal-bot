package io.github.signalbot.scan;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.application.scan.CompanyProfile;
import io.github.signalbot.domain.port.SourceFailureException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.Optional;

/**
 * Company profiles from Finnhub {@code /stock/profile2}.
 *
 * <p>Two limiters. {@code finnhub-scan} paces the scan at 40 calls a minute, so about 20 of the 60 a minute always stay
 * for the live news and earnings polling, whose wait is only 5 seconds. Each call also takes a permit of the shared
 * {@code finnhub} limiter, so the sum never exceeds the plan; when that one is used up the scan waits for the next
 * minute instead of failing. The {@code finnhub} circuit breaker is not used: a failing scan must not open it for the
 * live path.
 */
public class FinnhubProfileClient {

    static final String SOURCE = "finnhub/stock-profile2";
    /** Attempts of 5 seconds each (the shared limiter's wait): two minutes, twice its refresh period. */
    private static final int SHARED_PERMIT_ATTEMPTS = 24;

    private final RestClient finnhub;
    private final String token;
    private final RateLimiterRegistry limiters;

    public FinnhubProfileClient(RestClient finnhub, String token, RateLimiterRegistry limiters) {
        this.finnhub = finnhub;
        this.token = token;
        this.limiters = limiters;
    }

    /** The company behind {@code symbol}; empty when Finnhub does not know it. */
    @RateLimiter(name = "finnhub-scan")
    @Retry(name = "finnhub")
    public Optional<CompanyProfile> profile(String symbol) {
        waitForSharedPermit();
        JsonNode body;
        try {
            // The token goes in a header, so it cannot end up in an error message with the URL.
            body = finnhub.get()
                    .uri(b -> b.path("/stock/profile2").queryParam("symbol", symbol).build())
                    .header("X-Finnhub-Token", token)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            throw noAccess("HTTP " + e.getStatusCode().value());
        }
        if (body == null || !body.isObject()) {
            throw new SourceFailureException(SOURCE, "answer for " + symbol + " is missing or not an object");
        }
        if (body.hasNonNull("error")) {
            throw noAccess("an error instead of a profile: " + body.get("error").asText());
        }
        String name = body.path("name").asText("").strip();
        if (name.isEmpty()) {
            return Optional.empty();   // {} is Finnhub's answer for a symbol it does not know
        }
        return Optional.of(new CompanyProfile(symbol, name, body.path("finnhubIndustry").asText(""),
                body.path("country").asText("")));
    }

    private void waitForSharedPermit() {
        io.github.resilience4j.ratelimiter.RateLimiter shared = limiters.rateLimiter("finnhub");
        for (int i = 0; i < SHARED_PERMIT_ATTEMPTS; i++) {
            if (shared.acquirePermission()) {
                return;
            }
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }
        throw new SourceFailureException(SOURCE, "no free Finnhub call for two minutes");
    }

    private static SourceFailureException noAccess(String answer) {
        return new SourceFailureException(SOURCE, "Finnhub answered " + answer + ". This token or plan has no access "
                + "to company profiles (/stock/profile2), and without them the scan cannot tell sectors");
    }
}
