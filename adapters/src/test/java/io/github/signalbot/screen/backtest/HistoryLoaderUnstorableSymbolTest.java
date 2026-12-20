package io.github.signalbot.screen.backtest;

import io.github.signalbot.backtest.HistoryStore;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** AUTO-20261220-1: a listed symbol the store cannot name a file for is skipped before chunking, not fetched. */
class HistoryLoaderUnstorableSymbolTest {

    /** Friday 2026-11-27, 10:00 in New York. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-27T15:00:00Z"), ZoneOffset.UTC);

    private static final String ASSETS = "["
            + "{\"symbol\":\"AAA\",\"status\":\"active\",\"tradable\":true,\"exchange\":\"NYSE\"},"
            + "{\"symbol\":\"AB/C\",\"status\":\"active\",\"tradable\":true,\"exchange\":\"NYSE\"}"
            + "]";

    private static final String BARS = "{\"bars\":{\"AAA\":["
            + "{\"t\":\"2026-11-24T05:00:00Z\",\"o\":10,\"h\":11,\"l\":9,\"c\":10.5,\"v\":1000},"
            + "{\"t\":\"2026-11-25T05:00:00Z\",\"o\":10.5,\"h\":12,\"l\":10,\"c\":11,\"v\":1200}"
            + "]},\"next_page_token\":null}";

    private final RestClient.Builder tradingBuilder = RestClient.builder().baseUrl("https://paper-api.alpaca.markets");
    private final MockRestServiceServer trading = MockRestServiceServer.bindTo(tradingBuilder).build();
    private final RestClient.Builder dataBuilder = RestClient.builder().baseUrl("https://data.alpaca.markets");
    private final MockRestServiceServer data = MockRestServiceServer.bindTo(dataBuilder).build();

    @TempDir
    Path root;

    private static RequestMatcher noUnstorableSymbol() {
        return request -> {
            String query = request.getURI().getRawQuery();
            assertFalse(query.contains("AB/C") || query.contains("AB%2FC") || query.contains("AB%2fC"),
                    "bars request names AB/C: " + query);
        };
    }

    @Test
    void anUnstorableListedSymbolIsSkippedAndNeverFetched() {
        HistoryStore store = new HistoryStore(root);
        trading.expect(requestTo(containsString("/v2/assets")))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(ASSETS, MediaType.APPLICATION_JSON));
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andExpect(queryParam("symbols", "AAA"))
                .andExpect(queryParam("adjustment", "split"))
                .andExpect(noUnstorableSymbol())
                .andRespond(withSuccess(BARS, MediaType.APPLICATION_JSON));
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andExpect(queryParam("symbols", "AAA"))
                .andExpect(queryParam("adjustment", "raw"))
                .andExpect(noUnstorableSymbol())
                .andRespond(withSuccess(BARS, MediaType.APPLICATION_JSON));

        HistoryLoader.Summary summary = new HistoryLoader(
                new HistoryLoader.AlpacaRequests(tradingBuilder.build(), dataBuilder.build()), () -> store, CLOCK)
                .load();

        trading.verify();
        data.verify();
        assertEquals(2, summary.listed());
        assertEquals(Set.of("AAA"), summary.written());
        assertEquals(Set.of("AB/C"), summary.skipped().keySet());
        assertTrue(summary.skipped().get("AB/C").contains("not a storable symbol"), summary.skipped().toString());
        assertEquals(List.of(LocalDate.parse("2026-11-24"), LocalDate.parse("2026-11-25")),
                store.bars("AAA", HistoryStore.Series.ADJUSTED).stream().map(DailyBar::date).toList());
    }

    @Test
    void isStorableHoldsTheStoreSymbolTest() {
        assertTrue(HistoryStore.isStorable("AAA"));
        assertTrue(HistoryStore.isStorable("BRK.B"));
        assertFalse(HistoryStore.isStorable("AB/C"));
        assertFalse(HistoryStore.isStorable(null));
        assertFalse(HistoryStore.isStorable("x.raw"));
    }
}
