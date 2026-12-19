package io.github.signalbot.screen.backtest;

import io.github.signalbot.backtest.HistoryStore;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * AUTO-20261219-10: a bar {@link DailyBar} refuses counts only when the loader would keep it — after the series' last
 * stored date and before today. An old refused bar, re-fetched because another symbol of the chunk starts earlier,
 * must not block the stored symbol's new bars.
 */
class HistoryLoaderOldRefusedBarTest {

    /** Friday 2026-11-27, 10:00 in New York. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-27T15:00:00Z"), ZoneOffset.UTC);

    private final RestClient.Builder tradingBuilder = RestClient.builder().baseUrl("https://paper-api.alpaca.markets");
    private final MockRestServiceServer trading = MockRestServiceServer.bindTo(tradingBuilder).build();
    private final RestClient.Builder dataBuilder = RestClient.builder().baseUrl("https://data.alpaca.markets");
    private final MockRestServiceServer data = MockRestServiceServer.bindTo(dataBuilder).build();

    @TempDir
    Path root;

    private HistoryLoader loader(HistoryStore store) {
        return new HistoryLoader(new HistoryLoader.AlpacaRequests(tradingBuilder.build(), dataBuilder.build()),
                () -> store, CLOCK);
    }

    private void expectAssets(List<String> symbols) {
        String body = symbols.stream()
                .map(s -> "{\"symbol\":\"" + s + "\",\"status\":\"active\",\"tradable\":true,\"exchange\":\"NYSE\"}")
                .collect(Collectors.joining(",", "[", "]"));
        trading.expect(requestTo(containsString("/v2/assets")))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    private static String bar(String date, String price) {
        return "{\"t\":\"" + date + "T05:00:00Z\",\"o\":" + price + ",\"h\":" + price + ",\"l\":" + price
                + ",\"c\":" + price + ",\"v\":1000}";
    }

    /** High below low: {@link DailyBar} refuses it. */
    private static String refusedBar(String date) {
        return "{\"t\":\"" + date + "T05:00:00Z\",\"o\":10,\"h\":9,\"l\":11,\"c\":10,\"v\":1000}";
    }

    private static DailyBar daily(String date, String price) {
        BigDecimal p = new BigDecimal(price);
        return new DailyBar(LocalDate.parse(date), p, p, p, p, 1000);
    }

    @Test
    void anOldRefusedBarOfAStoredSymbolIsIgnoredAndItsNewBarsAreAppended() {
        HistoryStore store = new HistoryStore(root);
        store.append("OLD", List.of(daily("2026-11-20", "10")), List.of(daily("2026-11-20", "20")));
        expectAssets(List.of("NEW", "OLD"));
        for (String adjustment : List.of("split", "raw")) {
            String price = adjustment.equals("split") ? "11" : "21";
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("symbols", "NEW,OLD"))
                    .andExpect(queryParam("start", "2015-01-01"))   // NEW has nothing stored
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{\"NEW\":[" + bar("2026-11-24", "5") + "],\"OLD\":["
                            + refusedBar("2016-03-01") + "," + refusedBar("2026-11-20") + ","
                            + bar("2026-11-24", price) + "," + bar("2026-11-25", price)
                            + "]},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        }

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertTrue(summary.skipped().isEmpty(), summary.skipped().toString());
        assertEquals(Set.of("NEW", "OLD"), summary.written());
        assertEquals(List.of(daily("2026-11-20", "10"), daily("2026-11-24", "11"), daily("2026-11-25", "11")),
                store.adjusted("OLD"));
        assertEquals(List.of(daily("2026-11-20", "20"), daily("2026-11-24", "21"), daily("2026-11-25", "21")),
                store.raw("OLD"));
    }

    @Test
    void aRefusedBarAfterTheLastStoredDateStillSkipsTheSymbol() {
        HistoryStore store = new HistoryStore(root);
        store.append("OLD", List.of(daily("2026-11-20", "10")), List.of(daily("2026-11-20", "20")));
        expectAssets(List.of("NEW", "OLD"));
        for (String adjustment : List.of("split", "raw")) {
            String old = adjustment.equals("split")
                    ? bar("2026-11-24", "11") + "," + bar("2026-11-25", "11")
                    : bar("2026-11-24", "21") + "," + refusedBar("2026-11-25");
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{\"NEW\":[" + bar("2026-11-24", "5") + "],\"OLD\":[" + old
                            + "]},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        }

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertEquals(Set.of("OLD"), summary.skipped().keySet());
        assertTrue(summary.skipped().get("OLD").startsWith("raw: "), summary.skipped().get("OLD"));
        assertEquals(Set.of("NEW"), summary.written());
        assertEquals(List.of(daily("2026-11-20", "10")), store.adjusted("OLD"), "a skipped symbol writes neither");
        assertEquals(List.of(daily("2026-11-20", "20")), store.raw("OLD"));
    }

    @Test
    void aRefusedBarDatedTodayIsDroppedLikeAnyOpenSession() {
        HistoryStore store = new HistoryStore(root);
        store.append("OLD", List.of(daily("2026-11-20", "10")), List.of(daily("2026-11-20", "20")));
        expectAssets(List.of("OLD"));
        for (String adjustment : List.of("split", "raw")) {
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("start", "2026-11-20"))
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{\"OLD\":[" + bar("2026-11-24", "12") + ","
                            + refusedBar("2026-11-27") + "]},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        }

        HistoryLoader.Summary summary = loader(store).load();

        assertTrue(summary.skipped().isEmpty(), summary.skipped().toString());
        assertEquals(List.of(daily("2026-11-20", "10"), daily("2026-11-24", "12")), store.adjusted("OLD"));
    }
}
