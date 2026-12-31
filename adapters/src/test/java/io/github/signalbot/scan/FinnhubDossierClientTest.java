package io.github.signalbot.scan;

import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.news.FinnhubNewsMapper;
import io.github.signalbot.scan.Dossier.Earnings;
import io.github.signalbot.scan.Dossier.Headline;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** D-018: news and earnings of one stock for the review. */
class FinnhubDossierClientTest {

    private static final Instant NOW = Instant.parse("2027-01-02T05:00:00Z");
    private static final Instant SINCE = Instant.parse("2026-12-26T05:00:00Z");

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://finnhub.test/api/v1");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final FinnhubDossierClient client = new FinnhubDossierClient(builder.build(), "test-token",
            RateLimiterRegistry.ofDefaults(), new FinnhubNewsMapper());

    private static String news(String headline, String ts) {
        return "{\"headline\":\"" + headline + "\",\"source\":\"Wire\",\"datetime\":" + Instant.parse(ts).getEpochSecond()
                + "}";
    }

    @Test
    void theNewestDifferentHeadlinesComeFirstAndTheTokenStaysOutOfTheUrl() {
        server.expect(requestTo("https://finnhub.test/api/v1/company-news?symbol=KO&from=2026-12-26&to=2027-01-02"))
                .andExpect(header("X-Finnhub-Token", "test-token"))
                .andRespond(withSuccess("[" + String.join(",", news("old", "2026-12-27T00:00:00Z"),
                        news("newest", "2027-01-01T00:00:00Z"), news("Newest", "2026-12-31T00:00:00Z"),
                        news("", "2026-12-31T00:00:00Z"), news("middle", "2026-12-30T00:00:00Z")) + "]",
                        MediaType.APPLICATION_JSON));

        assertThat(client.news("KO", SINCE, NOW, 2)).containsExactly(
                new Headline(Instant.parse("2027-01-01T00:00:00Z"), "Wire", "newest"),
                new Headline(Instant.parse("2026-12-30T00:00:00Z"), "Wire", "middle"));
    }

    @Test
    void earningsComeOldestFirstAndAMissingNumberStaysMissing() {
        server.expect(requestTo("https://finnhub.test/api/v1/calendar/earnings?symbol=KO&from=2026-12-03&to=2027-02-01"))
                .andRespond(withSuccess("""
                        {"earningsCalendar":[
                          {"date":"2027-01-28","epsActual":null,"epsEstimate":0.55},
                          {"date":"2026-12-10","epsActual":0.6,"epsEstimate":0.5,"revenueActual":12000000000}]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.earnings("KO", LocalDate.parse("2026-12-03"), LocalDate.parse("2027-02-01")))
                .containsExactly(
                        new Earnings(LocalDate.parse("2026-12-10"), new BigDecimal("0.6"), new BigDecimal("0.5"),
                                new BigDecimal("12000000000"), null),
                        new Earnings(LocalDate.parse("2027-01-28"), null, new BigDecimal("0.55"), null, null));
    }

    @Test
    void anAnswerWithoutTheListIsAFailureNotNoEarnings() {
        server.expect(requestTo("https://finnhub.test/api/v1/calendar/earnings?symbol=KO&from=2026-12-03&to=2027-02-01"))
                .andRespond(withSuccess("{\"error\":\"no access\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.earnings("KO", LocalDate.parse("2026-12-03"), LocalDate.parse("2027-02-01")))
                .isInstanceOf(SourceFailureException.class);
    }
}
