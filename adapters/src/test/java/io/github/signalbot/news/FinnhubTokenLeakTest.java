package io.github.signalbot.news;

import io.github.signalbot.config.FinnhubProperties;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

/**
 * A Finnhub HTTP error (401, 429, 500) thrown out of the news feed or the earnings calendar never carries the API
 * token, which travels in the {@code token} query parameter: not in the message, not in {@code toString()}, not
 * anywhere in the cause or suppressed chain. Plain JUnit, fake HTTP through {@link MockRestServiceServer}, no
 * Spring context and no network (the resilience annotations are not active without a proxy, so each call is one
 * request).
 */
class FinnhubTokenLeakTest {

    private static final String TOKEN = "test-token-123";
    private static final String BASE_URL = "https://finnhub.io/api/v1";

    enum Failure {
        UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "{\"error\":\"Invalid API key.\"}"),
        TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "{\"error\":\"API limit reached. Please try again later.\"}"),
        SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error");

        final HttpStatus status;
        final String body;

        Failure(HttpStatus status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void newsFeedErrorNeverCarriesTheToken(Failure failure) {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(containsString("token=" + TOKEN)))
                .andRespond(withStatus(failure.status).contentType(MediaType.APPLICATION_JSON).body(failure.body));
        FinnhubNewsFeed feed = new FinnhubNewsFeed(builder.build(), props(), new FinnhubNewsMapper());

        assertNoTokenIn(failure, () -> feed.newsSince("AAPL", Instant.ofEpochSecond(1_760_000_000L)));
        server.verify();
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void earningsCalendarErrorNeverCarriesTheToken(Failure failure) {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(containsString("token=" + TOKEN)))
                .andRespond(withStatus(failure.status).contentType(MediaType.APPLICATION_JSON).body(failure.body));
        FinnhubEarningsCalendar calendar =
                new FinnhubEarningsCalendar(builder.build(), props(), new FinnhubEarningsMapper());

        assertNoTokenIn(failure,
                () -> calendar.upcoming("AAPL", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 21)));
        server.verify();
    }

    private static FinnhubProperties props() {
        return new FinnhubProperties(true, TOKEN, BASE_URL);
    }

    /** The call fails with the fake status (errors are not data, D-001) and no text of the chain holds the token. */
    private static void assertNoTokenIn(Failure failure, Executable call) {
        Throwable thrown = assertThrows(Throwable.class, call);

        RestClientResponseException http = assertInstanceOf(RestClientResponseException.class, thrown);
        assertEquals(failure.status.value(), http.getStatusCode().value());

        List<String> texts = textsOf(thrown);
        assertFalse(texts.isEmpty());
        for (String text : texts) {
            assertFalse(text.contains(TOKEN), () -> "token leaked in: " + text);
        }
        assertTrue(texts.stream().anyMatch(t -> t.contains(String.valueOf(failure.status.value()))),
                "the error still names its status");
    }

    /** Message, localized message and toString of every throwable in the cause and suppressed chain. */
    private static List<String> textsOf(Throwable root) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> queue = new ArrayList<>(List.of(root));
        List<String> texts = new ArrayList<>();
        while (!queue.isEmpty()) {
            Throwable t = queue.remove(0);
            if (t == null || !seen.add(t)) {
                continue;
            }
            addIfPresent(texts, t.getMessage());
            addIfPresent(texts, t.getLocalizedMessage());
            addIfPresent(texts, t.toString());
            if (t instanceof RestClientResponseException http) {
                addIfPresent(texts, http.getResponseBodyAsString());
                addIfPresent(texts, http.getStatusText());
                if (http.getResponseHeaders() != null) {
                    addIfPresent(texts, http.getResponseHeaders().toString());
                }
            }
            queue.add(t.getCause());
            queue.addAll(List.of(t.getSuppressed()));
        }
        return texts;
    }

    private static void addIfPresent(List<String> texts, String text) {
        if (text != null) {
            texts.add(text);
        }
    }
}
