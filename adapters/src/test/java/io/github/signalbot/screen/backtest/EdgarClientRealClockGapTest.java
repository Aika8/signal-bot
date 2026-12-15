package io.github.signalbot.screen.backtest;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

/**
 * AUTO-20261215-7: the pacing gap counts from the end of the previous request, so the gap the mock server sees
 * between two requests never depends on how long a request takes to reach it.
 */
class EdgarClientRealClockGapTest {

    private static final Map<String, String> ENV =
            Map.of(EdgarClient.USER_AGENT_ENV, "signal-bot-test placeholder-contact");
    private static final String DAILY = "https://www.sec.gov/Archives/edgar/daily-index/2024/QTR1/form.";
    private static final long MIN_GAP = EdgarClient.MIN_INTERVAL.toNanos();
    private static final List<String> DAYS = List.of("20240302", "20240303", "20240304", "20240305");

    @TempDir
    Path dataDir;

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private void fetchFourDays(EdgarClient client) {
        client.fetch(LocalDate.of(2024, 3, 2), LocalDate.of(2024, 3, 5));
        server.verify();
    }

    @Test
    void aSlowRequestDoesNotShortenTheGapBeforeTheNext() {
        // Fake clock: each request spends 70 ms between reaching the server and returning.
        AtomicLong now = new AtomicLong(5_000_000_000L);
        List<long[]> seen = new ArrayList<>(); // {arrival, end}
        for (String day : DAYS) {
            server.expect(requestTo(DAILY + day + ".idx"))
                    .andExpect(request -> seen.add(new long[] {now.get(), 0}))
                    .andRespond(request -> {
                        seen.get(seen.size() - 1)[1] = now.addAndGet(Duration.ofMillis(70).toNanos());
                        return withStatus(HttpStatus.NOT_FOUND).createResponse(request);
                    });
        }

        fetchFourDays(new EdgarClient(builder.build(), ENV, dataDir, now::get, d -> now.addAndGet(d.toNanos())));

        assertEquals(DAYS.size(), seen.size());
        for (int i = 1; i < seen.size(); i++) {
            long sinceEnd = seen.get(i)[0] - seen.get(i - 1)[1];
            assertTrue(sinceEnd >= MIN_GAP, "gap after the end of request " + (i - 1) + ": " + sinceEnd + " ns");
        }
    }

    @RepeatedTest(5)
    void realClockGapHoldsHoweverLongTheFirstRequestTakesToArrive() {
        // Real clock and real sleep; the first request is delayed on its way to the server (as a cold start is).
        List<Long> arrivals = new ArrayList<>();
        boolean[] first = {true};
        for (String day : DAYS) {
            server.expect(requestTo(DAILY + day + ".idx"))
                    .andExpect(request -> {
                        if (first[0]) {
                            first[0] = false;
                            try {
                                Thread.sleep(60);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new AssertionError(e);
                            }
                        }
                        arrivals.add(System.nanoTime());
                    })
                    .andRespond(withStatus(HttpStatus.NOT_FOUND));
        }

        fetchFourDays(new EdgarClient(builder.build(), ENV, dataDir));

        assertEquals(DAYS.size(), arrivals.size());
        for (int i = 1; i < arrivals.size(); i++) {
            long gap = arrivals.get(i) - arrivals.get(i - 1);
            assertTrue(gap >= MIN_GAP, "gap before request " + i + ": " + gap + " ns");
        }
    }
}
