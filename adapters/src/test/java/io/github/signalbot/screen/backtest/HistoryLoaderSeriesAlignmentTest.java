package io.github.signalbot.screen.backtest;

import io.github.signalbot.backtest.HistoryStore;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.nio.file.Files;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * AUTO-20261219-13: a symbol whose split-adjusted and raw series would not hold the same dates after a load is skipped
 * and listed, because the price scale between them (D-010 §4) needs both series on every day.
 */
class HistoryLoaderSeriesAlignmentTest {

    /** Friday 2026-11-27, 10:00 in New York. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-27T15:00:00Z"), ZoneOffset.UTC);

    private static final String D1 = "2026-11-23";
    private static final String D2 = "2026-11-24";
    private static final String D3 = "2026-11-25";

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

    private void expectBars(String adjustment, String barsObject) {
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andExpect(queryParam("adjustment", adjustment))
                .andRespond(withSuccess("{\"bars\":" + barsObject + ",\"next_page_token\":null}",
                        MediaType.APPLICATION_JSON));
    }

    private static String bars(String price, String... dates) {
        return List.of(dates).stream()
                .map(d -> "{\"t\":\"" + d + "T05:00:00Z\",\"o\":" + price + ",\"h\":" + price + ",\"l\":" + price
                        + ",\"c\":" + price + ",\"v\":1000}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static DailyBar daily(String date, String price) {
        BigDecimal p = new BigDecimal(price);
        return new DailyBar(LocalDate.parse(date), p, p, p, p, 1000);
    }

    private boolean anyFileOf(String symbol) throws Exception {
        try (var files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).anyMatch(f -> f.toString().contains(symbol));
        }
    }

    @Test
    void aSymbolWhoseRawAnswerLacksADayIsSkippedAndTheOtherIsWritten() throws Exception {
        HistoryStore store = new HistoryStore(root);
        expectAssets(List.of("AAA", "BBB"));
        expectBars("split", "{\"AAA\":" + bars("10", D1, D2, D3) + ",\"BBB\":" + bars("5", D1, D2) + "}");
        expectBars("raw", "{\"AAA\":" + bars("20", D1, D3) + ",\"BBB\":" + bars("15", D1, D2) + "}");

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertEquals(Set.of("AAA"), summary.skipped().keySet());
        String reason = summary.skipped().get("AAA");
        assertTrue(reason.contains(D2) && reason.contains("only in adjusted"), reason);
        assertFalse(anyFileOf("AAA"), "a skipped symbol writes neither series");
        assertTrue(store.adjusted("AAA").isEmpty());
        assertTrue(store.raw("AAA").isEmpty());
        assertEquals(Set.of("BBB"), summary.written());
        assertEquals(List.of(daily(D1, "5"), daily(D2, "5")), store.adjusted("BBB"));
        assertEquals(List.of(daily(D1, "15"), daily(D2, "15")), store.raw("BBB"));
    }

    @Test
    void aStoredSymbolIsNotChangedWhenTheNewAnswersDisagree() {
        HistoryStore store = new HistoryStore(root);
        store.append("AAA", List.of(daily(D1, "10")), List.of(daily(D1, "20")));
        expectAssets(List.of("AAA"));
        expectBars("split", "{\"AAA\":" + bars("10", D2) + "}");
        expectBars("raw", "{\"AAA\":" + bars("20", D2, D3) + "}");

        HistoryLoader.Summary summary = loader(store).load();

        assertEquals(Set.of("AAA"), summary.skipped().keySet());
        String reason = summary.skipped().get("AAA");
        assertTrue(reason.contains(D3) && reason.contains("only in raw"), reason);
        assertTrue(summary.written().isEmpty());
        assertEquals(List.of(daily(D1, "10")), store.adjusted("AAA"));
        assertEquals(List.of(daily(D1, "20")), store.raw("AAA"));
    }

    @Test
    void aSymbolLeftOneDayAheadByAnInterruptedRunCatchesUp() {
        HistoryStore store = new HistoryStore(root);
        store.append("CCC", HistoryStore.Series.ADJUSTED, List.of(daily(D1, "10"), daily(D2, "10")));
        store.append("CCC", HistoryStore.Series.RAW, List.of(daily(D1, "20")));
        expectAssets(List.of("CCC"));
        expectBars("split", "{\"CCC\":" + bars("10", D1, D2, D3) + "}");
        expectBars("raw", "{\"CCC\":" + bars("20", D1, D2, D3) + "}");

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertTrue(summary.skipped().isEmpty(), summary.skipped().toString());
        assertEquals(Set.of("CCC"), summary.written());
        assertEquals(List.of(daily(D1, "10"), daily(D2, "10"), daily(D3, "10")), store.adjusted("CCC"));
        assertEquals(List.of(daily(D1, "20"), daily(D2, "20"), daily(D3, "20")), store.raw("CCC"));
    }
}
