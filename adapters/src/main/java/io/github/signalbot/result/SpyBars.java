package io.github.signalbot.result;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.market.AlpacaBarsMapper;
import io.github.signalbot.market.AlpacaBarsQuery;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;

/** SPY's daily bars from Alpaca for the comparison (D-019). */
@Component
@ConditionalOnProperty(prefix = "signalbot.alpaca", name = "enabled", havingValue = "true")
public class SpyBars {

    static final String SYMBOL = "SPY";
    /** Calendar days that surely hold one completed session. */
    private static final int LOOKBACK_DAYS = 10;
    private static final LocalTime SETTLED = LocalTime.of(16, 20);

    /** A completed session and SPY's price at its close. */
    public record Close(LocalDate session, BigDecimal price) {
    }

    private final RestClient data;
    private final AlpacaBarsMapper mapper;

    public SpyBars(RestClient alpacaDataRestClient, AlpacaBarsMapper mapper) {
        this.data = alpacaDataRestClient;
        this.mapper = mapper;
    }

    /**
     * The close of the last session over at {@code now}, not adjusted for anything. Today's counts from 16:20 New York:
     * the close plus the 15 minutes the free data lags.
     */
    @Retry(name = "alpaca")
    @CircuitBreaker(name = "alpaca")
    public Close lastClose(Instant now) {
        ZonedDateTime newYork = now.atZone(AlpacaBarsQuery.NEW_YORK);
        LocalDate today = newYork.toLocalDate();
        boolean todayIsOver = !newYork.toLocalTime().isBefore(SETTLED);
        List<DailyBar> bars = bars(today.minusDays(LOOKBACK_DAYS), AlpacaBarsQuery.RAW_ADJUSTMENT).stream()
                .filter(b -> b.date().isBefore(today) || todayIsOver && b.date().equals(today)).toList();
        if (bars.isEmpty()) {
            throw new SourceFailureException("alpaca", "no completed " + SYMBOL + " session as of " + now);
        }
        DailyBar last = bars.get(bars.size() - 1);
        return new Close(last.date(), last.close());
    }

    /**
     * SPY's newest price divided by its close on {@code from}, splits and dividends included. Today's unfinished bar
     * counts as the newest price, as the wallet is valued at current prices too.
     */
    @Retry(name = "alpaca")
    @CircuitBreaker(name = "alpaca")
    public BigDecimal growthSince(LocalDate from) {
        List<DailyBar> bars = bars(from, "all");
        if (bars.isEmpty() || !bars.get(0).date().equals(from)) {
            throw new SourceFailureException("alpaca", "the first " + SYMBOL + " bar is "
                    + (bars.isEmpty() ? "missing" : "of " + bars.get(0).date()) + ", not of " + from);
        }
        return bars.get(bars.size() - 1).close().divide(bars.get(0).close(), MathContext.DECIMAL64);
    }

    private List<DailyBar> bars(LocalDate start, String adjustment) {
        return mapper.toBars(SYMBOL, data.get()
                .uri(b -> b.path("/v2/stocks/{s}/bars")
                        .queryParam("timeframe", "1Day").queryParam("start", start)
                        .queryParam("limit", AlpacaBarsQuery.PAGE_LIMIT).queryParam("sort", "asc")
                        .queryParam("adjustment", adjustment).queryParam("feed", AlpacaBarsQuery.FEED)
                        .build(SYMBOL))
                .retrieve()
                .body(JsonNode.class));
    }
}
