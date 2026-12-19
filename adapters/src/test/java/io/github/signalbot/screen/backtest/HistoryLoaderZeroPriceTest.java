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
 * AUTO-20261219-14: a bar with a zero open, high, low or close is a data error the backtest cannot scale
 * ({@code PriceScale}); inside the loader's window it skips the symbol like a bar {@link DailyBar} refuses. Outside
 * the window it is ignored. Zero volume is allowed.
 */
class HistoryLoaderZeroPriceTest {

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

    private void expectBars(String splitBody, String rawBody) {
        for (String adjustment : List.of("split", "raw")) {
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{" + (adjustment.equals("split") ? splitBody : rawBody)
                            + "},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        }
    }

    private static String bar(String date, String o, String h, String l, String c, long v) {
        return "{\"t\":\"" + date + "T05:00:00Z\",\"o\":" + o + ",\"h\":" + h + ",\"l\":" + l + ",\"c\":" + c
                + ",\"v\":" + v + "}";
    }

    private static String bar(String date, String price) {
        return bar(date, price, price, price, price, 1000);
    }

    private static DailyBar daily(String date, String price) {
        BigDecimal p = new BigDecimal(price);
        return new DailyBar(LocalDate.parse(date), p, p, p, p, 1000);
    }

    @Test
    void aZeroCloseInsideTheWindowSkipsTheSymbolAndNamesSeriesDateAndField() {
        HistoryStore store = new HistoryStore(root);
        expectAssets(List.of("AAA", "ZZZ"));
        String good = "\"AAA\":[" + bar("2026-11-24", "5") + "]";
        expectBars(good + ",\"ZZZ\":[" + bar("2026-11-23", "8") + "," + bar("2026-11-24", "8", "9", "0", "0", 1000)
                        + "]",
                good + ",\"ZZZ\":[" + bar("2026-11-23", "8") + "," + bar("2026-11-24", "8") + "]");

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertEquals(Set.of("ZZZ"), summary.skipped().keySet());
        String reason = summary.skipped().get("ZZZ");
        assertTrue(reason.startsWith("split: "), reason);
        assertTrue(reason.contains("2026-11-24"), reason);
        assertTrue(reason.contains("close"), reason);
        assertEquals(Set.of("AAA"), summary.written());
        assertEquals(List.of(daily("2026-11-24", "5")), store.adjusted("AAA"));
        assertTrue(store.adjusted("ZZZ").isEmpty(), "a skipped symbol writes neither");
        assertTrue(store.raw("ZZZ").isEmpty());
    }

    @Test
    void aZeroCloseOnlyInTheRawSeriesSkipsTheSymbolAndNamesSeriesDateAndField() {
        HistoryStore store = new HistoryStore(root);
        expectAssets(List.of("AAA", "ZZZ"));
        String good = "\"AAA\":[" + bar("2026-11-24", "5") + "]";
        expectBars(good + ",\"ZZZ\":[" + bar("2026-11-23", "8") + "," + bar("2026-11-24", "8") + "]",
                good + ",\"ZZZ\":[" + bar("2026-11-23", "8") + "," + bar("2026-11-24", "8", "9", "0", "0", 1000)
                        + "]");

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertEquals(Set.of("ZZZ"), summary.skipped().keySet());
        String reason = summary.skipped().get("ZZZ");
        assertTrue(reason.startsWith("raw: zero "), reason);
        assertTrue(reason.contains("close"), reason);
        assertTrue(reason.contains("2026-11-24"), reason);
        assertEquals(Set.of("AAA"), summary.written());
        assertEquals(List.of(daily("2026-11-24", "5")), store.adjusted("AAA"));
        assertEquals(List.of(daily("2026-11-24", "5")), store.raw("AAA"));
        assertTrue(store.adjusted("ZZZ").isEmpty(), "a skipped symbol writes neither");
        assertTrue(store.raw("ZZZ").isEmpty());
    }

    @Test
    void aZeroOpenInTheSplitSeriesSkipsTheSymbol() {
        assertSplitZeroSkips(bar("2026-11-24", "0", "9", "0", "5", 1000), "open");
    }

    @Test
    void aZeroLowInTheSplitSeriesSkipsTheSymbol() {
        assertSplitZeroSkips(bar("2026-11-24", "5", "9", "0", "5", 1000), "low");
    }

    @Test
    void aZeroHighInTheSplitSeriesSkipsTheSymbol() {
        assertSplitZeroSkips(bar("2026-11-24", "0"), "high");
    }

    private void assertSplitZeroSkips(String zeroBar, String field) {
        HistoryStore store = new HistoryStore(root);
        expectAssets(List.of("AAA", "ZZZ"));
        String good = "\"AAA\":[" + bar("2026-11-24", "5") + "]";
        expectBars(good + ",\"ZZZ\":[" + zeroBar + "]", good + ",\"ZZZ\":[" + bar("2026-11-24", "8") + "]");

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertEquals(Set.of("ZZZ"), summary.skipped().keySet());
        String reason = summary.skipped().get("ZZZ");
        assertTrue(reason.startsWith("split: zero "), reason);
        assertTrue(reason.contains(field), reason);
        assertTrue(reason.contains("2026-11-24"), reason);
        assertEquals(Set.of("AAA"), summary.written());
        assertTrue(store.raw("ZZZ").isEmpty());
    }

    @Test
    void aZeroPriceBeforeTheLastStoredDateIsIgnoredAndNewBarsAreAppended() {
        HistoryStore store = new HistoryStore(root);
        store.append("OLD", List.of(daily("2026-11-20", "10")), List.of(daily("2026-11-20", "20")));
        expectAssets(List.of("NEW", "OLD"));
        for (String adjustment : List.of("split", "raw")) {
            String price = adjustment.equals("split") ? "11" : "21";
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("start", "2015-01-01"))   // NEW has nothing stored
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{\"NEW\":[" + bar("2026-11-24", "5") + "],\"OLD\":["
                            + bar("2016-03-01", "0") + "," + bar("2026-11-20", "10", "10", "0", "0", 1000) + ","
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
    void zeroVolumeIsAHaltedDayAndIsWritten() {
        HistoryStore store = new HistoryStore(root);
        expectAssets(List.of("AAA"));
        String halted = "\"AAA\":[" + bar("2026-11-24", "5", "5", "5", "5", 0) + "]";
        expectBars(halted, halted);

        HistoryLoader.Summary summary = loader(store).load();

        assertTrue(summary.skipped().isEmpty(), summary.skipped().toString());
        assertEquals(Set.of("AAA"), summary.written());
        BigDecimal p = new BigDecimal("5");
        assertEquals(List.of(new DailyBar(LocalDate.parse("2026-11-24"), p, p, p, p, 0)), store.adjusted("AAA"));
    }
}
