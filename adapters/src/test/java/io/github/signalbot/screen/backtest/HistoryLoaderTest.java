package io.github.signalbot.screen.backtest;

import io.github.signalbot.backtest.HistoryStore;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** BT-021: the loader reads the assets list, then both price series of every symbol, 100 symbols a request. */
class HistoryLoaderTest {

    /** Friday 2026-11-27, 10:00 in New York: a bar dated 2026-11-27 may be the open session. */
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

    private static String resource(String name) throws IOException {
        try (InputStream in = HistoryLoaderTest.class.getResourceAsStream("/alpaca/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String assets(List<String> symbols) {
        return symbols.stream()
                .map(s -> "{\"symbol\":\"" + s + "\",\"status\":\"active\",\"tradable\":true,\"exchange\":\"NYSE\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static String bar(String date, String price) {
        return "{\"t\":\"" + date + "T05:00:00Z\",\"o\":" + price + ",\"h\":" + price + ",\"l\":" + price
                + ",\"c\":" + price + ",\"v\":1000}";
    }

    private static DailyBar daily(String date, String price) {
        BigDecimal p = new BigDecimal(price);
        return new DailyBar(LocalDate.parse(date), p, p, p, p, 1000);
    }

    private static RequestMatcher noEnd() {
        return request -> assertNull(UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().get("end"),
                "no end parameter");
    }

    private static RequestMatcher noPageToken() {
        return request -> assertNull(
                UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().get("page_token"),
                "first page has no page_token");
    }

    private void expectAssets(String body) {
        trading.expect(requestTo(containsString("/v2/assets")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(queryParam("status", "active"))
                .andExpect(queryParam("asset_class", "us_equity"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    private static List<LocalDate> dates(List<DailyBar> bars) {
        return bars.stream().map(DailyBar::date).toList();
    }

    @Test
    void firstLoadReadsBothSeriesFrom2015FollowsPagesAndSkipsARefusedSymbol() throws IOException {
        HistoryStore store = new HistoryStore(root);
        expectAssets(resource("assets-us-equity.json"));
        String symbols = "AAA,BBB,CCC,DDD,EEE,ETFX";
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(queryParam("symbols", symbols))
                .andExpect(queryParam("timeframe", "1Day"))
                .andExpect(queryParam("start", "2015-01-01"))
                .andExpect(queryParam("adjustment", "split"))
                .andExpect(queryParam("feed", "sip"))
                .andExpect(noEnd())
                .andExpect(noPageToken())
                .andRespond(withSuccess(resource("bars-multi-split-page1.json"), MediaType.APPLICATION_JSON));
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andExpect(queryParam("symbols", symbols))
                .andExpect(queryParam("start", "2015-01-01"))
                .andExpect(queryParam("adjustment", "split"))
                .andExpect(queryParam("feed", "sip"))
                // The matcher sees the raw query: the token's "+/=" go out percent-encoded, not as literals.
                .andExpect(queryParam("page_token", "QkJCfDIwMjYtMTEtMjQ%2B%2F%3D"))
                .andExpect(noEnd())
                .andRespond(withSuccess(resource("bars-multi-split-page2.json"), MediaType.APPLICATION_JSON));
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andExpect(queryParam("symbols", symbols))
                .andExpect(queryParam("start", "2015-01-01"))
                .andExpect(queryParam("adjustment", "raw"))
                .andExpect(queryParam("feed", "sip"))
                .andExpect(noEnd())
                .andExpect(noPageToken())
                .andRespond(withSuccess(resource("bars-multi-raw.json"), MediaType.APPLICATION_JSON));

        HistoryLoader.Summary summary = loader(store).load();

        trading.verify();
        data.verify();
        assertEquals(6, summary.listed());
        assertEquals(Set.of("AAA", "BBB"), summary.written());
        assertEquals(Set.of("CCC"), summary.skipped().keySet(), "CCC's raw bar has high < low");
        assertTrue(summary.skipped().get("CCC").contains("high"), summary.skipped().get("CCC"));

        LocalDate d24 = LocalDate.parse("2026-11-24");
        LocalDate d25 = LocalDate.parse("2026-11-25");
        assertEquals(List.of(d24, d25), dates(store.adjusted("AAA")));
        assertEquals(new BigDecimal("21.0"), store.adjusted("AAA").get(1).close());
        assertEquals(List.of(d24, d25), dates(store.raw("AAA")));
        assertEquals(new BigDecimal("42.0"), store.raw("AAA").get(1).close());
        assertEquals(List.of(d24, d25), dates(store.adjusted("BBB")), "bars of both pages; today's bar dropped");
        assertEquals(List.of(d24, d25), dates(store.raw("BBB")), "today's bar dropped");
        assertTrue(store.adjusted("CCC").isEmpty(), "a skipped symbol writes neither series");
        assertTrue(store.raw("CCC").isEmpty());
        assertEquals(List.of("AAA", "BBB"), store.symbols());
    }

    @Test
    void laterLoadStartsAtTheChunksEarliestLastDateAndAppendsOnlyNewerBars() {
        HistoryStore store = new HistoryStore(root);
        store.append("AAA", List.of(daily("2026-11-23", "20"), daily("2026-11-24", "21")),
                List.of(daily("2026-11-23", "40"), daily("2026-11-24", "42")));
        store.append("BBB", List.of(daily("2026-11-20", "10")), List.of(daily("2026-11-20", "10")));
        expectAssets(assets(List.of("AAA", "BBB")));
        for (String adjustment : List.of("split", "raw")) {
            String a = adjustment.equals("split") ? "99" : "199";
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("symbols", "AAA,BBB"))
                    .andExpect(queryParam("start", "2026-11-20"))
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{\"AAA\":[" + bar("2026-11-20", a) + "," + bar("2026-11-24", a)
                            + "," + bar("2026-11-25", "22") + "],\"BBB\":[" + bar("2026-11-20", "99") + ","
                            + bar("2026-11-24", "11") + "]},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        }

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertEquals(Set.of("AAA", "BBB"), summary.written());
        assertTrue(summary.skipped().isEmpty());
        assertEquals(List.of(daily("2026-11-23", "20"), daily("2026-11-24", "21"), daily("2026-11-25", "22")),
                store.adjusted("AAA"), "stored bars stay; only the bar after the last date is added");
        assertEquals(List.of(daily("2026-11-23", "40"), daily("2026-11-24", "42"), daily("2026-11-25", "22")),
                store.raw("AAA"));
        assertEquals(List.of(daily("2026-11-20", "10"), daily("2026-11-24", "11")), store.adjusted("BBB"));
        assertEquals(List.of(daily("2026-11-20", "10"), daily("2026-11-24", "11")), store.raw("BBB"));
    }

    @Test
    void secondRunWithNothingNewWritesNothing() throws IOException {
        HistoryStore store = new HistoryStore(root);
        store.append("AAA", List.of(daily("2026-11-25", "20")), List.of(daily("2026-11-25", "40")));
        Path adjustedFile = root.resolve("AAA.csv");
        Path rawFile = root.resolve("AAA.raw.csv");
        FileTime old = FileTime.from(Instant.parse("2026-01-01T00:00:00Z"));
        Files.setLastModifiedTime(adjustedFile, old);
        Files.setLastModifiedTime(rawFile, old);
        String adjustedBefore = Files.readString(adjustedFile);
        String rawBefore = Files.readString(rawFile);
        expectAssets(assets(List.of("AAA")));
        for (String adjustment : List.of("split", "raw")) {
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("start", "2026-11-25"))
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{\"AAA\":[" + bar("2026-11-25", "25") + ","
                            + bar("2026-11-27", "26") + "]},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        }

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertTrue(summary.written().isEmpty());
        assertTrue(summary.skipped().isEmpty());
        assertEquals(old, Files.getLastModifiedTime(adjustedFile), "the file is not rewritten");
        assertEquals(old, Files.getLastModifiedTime(rawFile));
        assertEquals(adjustedBefore, Files.readString(adjustedFile));
        assertEquals(rawBefore, Files.readString(rawFile));
        try (var files = Files.list(root)) {
            assertEquals(2, files.count(), "no new file");
        }
    }

    @Test
    void anEmptyAnswerWritesNothing() {
        HistoryStore store = new HistoryStore(root);
        expectAssets(assets(List.of("AAA")));
        for (String adjustment : List.of("split", "raw")) {
            data.expect(requestTo(containsString("/v2/stocks/bars")))
                    .andExpect(queryParam("adjustment", adjustment))
                    .andRespond(withSuccess("{\"bars\":{},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
        }

        HistoryLoader.Summary summary = loader(store).load();

        assertTrue(summary.written().isEmpty());
        assertFalse(Files.exists(root.resolve("AAA.csv")));
    }

    @Test
    void asksForAtMostOneHundredSymbolsARequest() {
        HistoryStore store = new HistoryStore(root);
        List<String> symbols = IntStream.range(0, 150).mapToObj(i -> String.format("S%03d", i)).toList();
        expectAssets(assets(symbols));
        List<List<String>> chunks = List.of(symbols.subList(0, 100), symbols.subList(100, 150));
        List<String> seen = new ArrayList<>();
        for (List<String> chunk : chunks) {
            for (String adjustment : List.of("split", "raw")) {
                data.expect(requestTo(containsString("/v2/stocks/bars")))
                        .andExpect(queryParam("symbols", String.join(",", chunk)))
                        .andExpect(queryParam("adjustment", adjustment))
                        .andExpect(queryParam("start", "2015-01-01"))
                        .andExpect(request -> seen.add(adjustment))
                        .andRespond(withSuccess("{\"bars\":{\"" + chunk.get(0) + "\":[" + bar("2026-11-25", "7")
                                + "]},\"next_page_token\":null}", MediaType.APPLICATION_JSON));
            }
        }

        HistoryLoader.Summary summary = loader(store).load();

        data.verify();
        assertEquals(List.of("split", "raw", "split", "raw"), seen);
        assertEquals(150, summary.listed());
        assertEquals(Set.of("S000", "S100"), summary.written());
    }

    @Test
    void aMalformedBarFieldIsASourceFailureNotASkip() {
        HistoryStore store = new HistoryStore(root);
        expectAssets(assets(List.of("AAA")));
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andRespond(withSuccess("{\"bars\":{\"AAA\":[{\"t\":\"2026-11-25T05:00:00Z\",\"o\":1,\"h\":1,\"l\":1,"
                        + "\"v\":1}]}}", MediaType.APPLICATION_JSON));

        assertThrows(SourceFailureException.class, () -> loader(store).load());
        assertFalse(Files.exists(root.resolve("AAA.csv")));
    }

    @Test
    void barsForASymbolNotRequestedAreASourceFailure() {
        HistoryStore store = new HistoryStore(root);
        expectAssets(assets(List.of("AAA")));
        data.expect(requestTo(containsString("/v2/stocks/bars")))
                .andRespond(withSuccess("{\"bars\":{\"ZZZ\":[" + bar("2026-11-25", "1") + "]}}",
                        MediaType.APPLICATION_JSON));

        assertThrows(SourceFailureException.class, () -> loader(store).load());
    }
}
