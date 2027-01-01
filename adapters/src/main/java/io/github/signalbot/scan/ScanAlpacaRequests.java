package io.github.signalbot.scan;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.market.AlpacaBarsQuery;
import io.github.signalbot.market.AlpacaMarketRequests;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;

/**
 * The scan's Alpaca requests, paced by the {@code alpaca-scan} limiter so that the live snapshots (the exit guard's
 * safety net) always keep part of the 200 requests a minute. They deliberately do not use the {@code alpaca} circuit
 * breaker: a failing scan must not open it for the live path.
 */
public class ScanAlpacaRequests extends AlpacaMarketRequests {

    private final RestClient trading;

    public ScanAlpacaRequests(RestClient trading, RestClient data) {
        super(trading, data);
        this.trading = trading;
    }

    @Override
    @RateLimiter(name = "alpaca-scan")
    @Retry(name = "alpaca")
    public JsonNode assets() {
        return super.assets();
    }

    @Override
    @RateLimiter(name = "alpaca-scan")
    @Retry(name = "alpaca")
    public JsonNode bars(AlpacaBarsQuery.MultiSymbol query) {
        return super.bars(query);
    }

    /** {@code GET /v2/calendar}: the exchange's trading days from {@code start} to {@code end}, both inclusive. */
    @RateLimiter(name = "alpaca-scan")
    @Retry(name = "alpaca")
    public JsonNode calendar(LocalDate start, LocalDate end) {
        return trading.get()
                .uri(b -> b.path("/v2/calendar")
                        .queryParam("start", start)
                        .queryParam("end", end)
                        .build())
                .retrieve()
                .body(JsonNode.class);
    }
}
