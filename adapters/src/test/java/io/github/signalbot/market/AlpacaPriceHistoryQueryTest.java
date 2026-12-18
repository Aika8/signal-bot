package io.github.signalbot.market;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.hamcrest.Matchers.startsWith;

/**
 * SB-951 (issue #12): the daily-bars request {@link AlpacaPriceHistory} sends, and which bar counts as "today"
 * in New York, pinned with a fixed {@link Clock}.
 */
class AlpacaPriceHistoryQueryTest {

    private static final String BASE = "https://data.alpaca.markets";

    /** Newest first, as with sort=desc: the sessions of 15, 16 and 17 December 2026. */
    private static final String BARS = "{\"bars\":["
            + "{\"t\":\"2026-12-17T05:00:00Z\",\"o\":12,\"h\":12.5,\"l\":11.5,\"c\":12,\"v\":1000000},"
            + "{\"t\":\"2026-12-16T05:00:00Z\",\"o\":11,\"h\":11.5,\"l\":10.5,\"c\":11,\"v\":1000000},"
            + "{\"t\":\"2026-12-15T05:00:00Z\",\"o\":10,\"h\":10.5,\"l\":9.5,\"c\":10,\"v\":1000000}"
            + "],\"symbol\":\"AAPL\",\"next_page_token\":null}";

    private static List<LocalDate> dates(List<DailyBar> bars) {
        return bars.stream().map(DailyBar::date).toList();
    }

    private static List<DailyBar> fetch(String instant, String expectedStart) {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(startsWith(BASE + "/v2/stocks/AAPL/bars?")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(queryParam("timeframe", "1Day"))
                .andExpect(queryParam("start", expectedStart))
                .andExpect(queryParam("limit", "3"))
                .andExpect(queryParam("sort", "desc"))
                .andExpect(queryParam("adjustment", "split"))
                .andExpect(queryParam("feed", "sip"))
                .andRespond(withSuccess(BARS, MediaType.APPLICATION_JSON));
        AlpacaPriceHistory history = new AlpacaPriceHistory(builder.build(), new AlpacaBarsMapper(),
                Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));

        List<DailyBar> bars = history.dailyBars("AAPL", 2);

        server.verify();
        return bars;
    }

    @Test
    void duringTheSessionTodaysBarIsDropped() {
        // 15:00 in New York (EST, UTC-5) on 17 December: the 17th's bar may still be open.
        // start = today - (2 * count + 10) days = 17 Dec - 14 days; limit = count + 1.
        List<DailyBar> bars = fetch("2026-12-17T20:00:00Z", "2026-12-03");

        assertEquals(List.of(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 16)), dates(bars));
    }

    @Test
    void nextMorningYesterdaysBarIsTheLastCompletedOne() {
        // 09:00 in New York on 18 December: the 17th's session is closed and becomes the newest bar.
        List<DailyBar> bars = fetch("2026-12-18T14:00:00Z", "2026-12-04");

        assertEquals(List.of(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 17)), dates(bars));
    }

    @Test
    void todayIsTheNewYorkDateNotTheUtcDate() {
        // 03:00 UTC on 18 December is still 22:00 on 17 December in New York: "today" is the 17th.
        List<DailyBar> bars = fetch("2026-12-18T03:00:00Z", "2026-12-03");

        assertEquals(List.of(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 16)), dates(bars));
    }
}
