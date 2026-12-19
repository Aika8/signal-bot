package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.PriceHistory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.util.List;

/**
 * Daily bars from Alpaca {@code /v2/stocks/{symbol}/bars?timeframe=1Day}. Loaded only
 * when {@code signalbot.alpaca.enabled=true}. Parsing is delegated to
 * {@link AlpacaBarsMapper} (unit-tested); this class owns only the HTTP call.
 *
 * <p>The request is {@link AlpacaBarsQuery}: the newest {@code count + 1} bars since a look-back start;
 * a bar dated today (America/New_York) is then dropped: it may be the still-open session.
 */
@Component
@ConditionalOnProperty(prefix = "signalbot.alpaca", name = "enabled", havingValue = "true")
public class AlpacaPriceHistory implements PriceHistory {

    private final RestClient data;
    private final AlpacaBarsMapper mapper;
    private final Clock clock;

    @Autowired
    public AlpacaPriceHistory(RestClient alpacaDataRestClient, AlpacaBarsMapper mapper) {
        this(alpacaDataRestClient, mapper, Clock.systemUTC());
    }

    AlpacaPriceHistory(RestClient alpacaDataRestClient, AlpacaBarsMapper mapper, Clock clock) {
        this.data = alpacaDataRestClient;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    @Retry(name = "alpaca")
    @CircuitBreaker(name = "alpaca")
    public List<DailyBar> dailyBars(String symbol, int count) {
        if (count < 1) {
            throw new IllegalArgumentException("count must be positive: " + count);
        }
        AlpacaBarsQuery query = AlpacaBarsQuery.of(symbol, count, clock);
        // A transport failure (timeout, reset, 5xx) propagates as RestClientException so the "alpaca" retry
        // sees it; only a malformed body becomes SourceFailureException (from the mapper), which is not retried.
        JsonNode body = data.get()
                .uri(query::uri)
                .retrieve()
                .body(JsonNode.class);
        return mapper.completedBars(symbol, body, query.today(), count);
    }
}
