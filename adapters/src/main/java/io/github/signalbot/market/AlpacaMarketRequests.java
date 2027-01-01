package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.web.client.RestClient;

/**
 * The Alpaca requests that cover the whole market: the assets list and multi-symbol daily bars. Shared by the history
 * loader (D-010 §6) and the market scan (D-017), each with a bean of its own subclass, so that the resilience
 * annotations go through the Spring proxy.
 */
public class AlpacaMarketRequests {

    private final RestClient trading;
    private final RestClient data;

    public AlpacaMarketRequests(RestClient trading, RestClient data) {
        this.trading = trading;
        this.data = data;
    }

    /** {@code GET /v2/assets?status=active&asset_class=us_equity} on the trading API. */
    @Retry(name = "alpaca")
    public JsonNode assets() {
        return trading.get()
                .uri(b -> b.path("/v2/assets")
                        .queryParam("status", "active")
                        .queryParam("asset_class", "us_equity")
                        .build())
                .retrieve()
                .body(JsonNode.class);
    }

    /** One page of multi-symbol daily bars on the data API. */
    @Retry(name = "alpaca")
    public JsonNode bars(AlpacaBarsQuery.MultiSymbol query) {
        return data.get()
                .uri(query::uri)
                .retrieve()
                .body(JsonNode.class);
    }
}
