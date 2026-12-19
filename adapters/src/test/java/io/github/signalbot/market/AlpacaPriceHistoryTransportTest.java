package io.github.signalbot.market;

import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * AUTO-20261219-2 (replaces SB-955, issue #467): a transport failure on the daily-bars request reaches the caller
 * (and the {@code alpaca} retry) as {@link RestClientException}; only a malformed body is a
 * {@link SourceFailureException}, which that retry ignores.
 */
class AlpacaPriceHistoryTransportTest {

    private static final String BASE = "https://data.alpaca.markets";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-17T20:00:00Z"), ZoneOffset.UTC);

    private final RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AlpacaPriceHistory history = new AlpacaPriceHistory(builder.build(), new AlpacaBarsMapper(), CLOCK);

    @Test
    void serverErrorPropagatesAsRestClientException() {
        server.expect(requestTo(startsWith(BASE + "/v2/stocks/AAPL/bars?"))).andRespond(withServerError());

        RestClientException e = assertThrows(RestClientException.class, () -> history.dailyBars("AAPL", 2));

        // RestClientException and SourceFailureException are unrelated types: no wrapping happened.
        assertInstanceOf(HttpServerErrorException.class, e);
        server.verify();
    }

    @Test
    void ioFailurePropagatesAsRestClientException() {
        server.expect(requestTo(startsWith(BASE + "/v2/stocks/AAPL/bars?")))
                .andRespond(withException(new IOException("connection reset")));

        assertThrows(RestClientException.class, () -> history.dailyBars("AAPL", 2));
        server.verify();
    }

    @Test
    void malformedBodyIsStillASourceFailure() {
        server.expect(requestTo(startsWith(BASE + "/v2/stocks/AAPL/bars?")))
                .andRespond(withSuccess("{\"bars\":\"not an array\"}", MediaType.APPLICATION_JSON));

        assertThrows(SourceFailureException.class, () -> history.dailyBars("AAPL", 2));
        server.verify();
    }
}
