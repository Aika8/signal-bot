package io.github.signalbot.scan;

import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.signalbot.application.scan.CompanyProfile;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** D-017: company profiles; the free plan's access to them is not certain, so a refusal must say so plainly. */
class FinnhubProfileClientTest {

    private static final String URL = "https://finnhub.test/api/v1/stock/profile2?symbol=";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://finnhub.test/api/v1");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private FinnhubProfileClient client(RateLimiterRegistry limiters) {
        return new FinnhubProfileClient(builder.build(), "test-token", limiters);
    }

    private FinnhubProfileClient client() {
        return client(RateLimiterRegistry.ofDefaults());
    }

    @Test
    void readsTheProfileAndSendsTheTokenInAHeaderOnly() {
        server.expect(requestTo(URL + "BRK.B")).andExpect(header("X-Finnhub-Token", "test-token"))
                .andRespond(withSuccess("""
                        {"country":"US","finnhubIndustry":"Financial Services","name":"Berkshire Hathaway Inc"}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client().profile("BRK.B"))
                .contains(new CompanyProfile("BRK.B", "Berkshire Hathaway Inc", "Financial Services", "US"));
        server.verify();
    }

    @Test
    void anEmptyObjectMeansAnUnknownCompany() {
        server.expect(requestTo(URL + "NOPE")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThat(client().profile("NOPE")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void aRefusalSaysThatThePlanHasNoAccess(int status) {
        server.expect(requestTo(URL + "AAPL")).andRespond(withStatus(HttpStatus.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"You don't have access to this resource.\"}"));

        assertThatThrownBy(() -> client().profile("AAPL")).isInstanceOf(SourceFailureException.class)
                .hasMessageContaining("HTTP " + status)
                .hasMessageContaining("no access to company profiles (/stock/profile2)")
                .hasMessageNotContaining("test-token");
    }

    @Test
    void anErrorInsideA200IsARefusalToo() {
        server.expect(requestTo(URL + "AAPL")).andRespond(withSuccess(
                "{\"error\":\"You don't have access to this resource.\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client().profile("AAPL")).isInstanceOf(SourceFailureException.class)
                .hasMessageContaining("no access to company profiles");
    }

    @Test
    void aServerErrorStaysAnHttpErrorSoItIsRetried() {
        server.expect(requestTo(URL + "AAPL")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> client().profile("AAPL")).isInstanceOf(HttpServerErrorException.class);
    }

    /** The shared limiter gives up on a waiting caller after its timeout; the scan keeps asking. */
    @Test
    void waitsForTheSharedLimiterLongerThanItsOwnTimeout() {
        RateLimiterRegistry limiters = RateLimiterRegistry.ofDefaults();
        var shared = limiters.rateLimiter("finnhub", RateLimiterConfig.custom().limitForPeriod(1)
                .limitRefreshPeriod(Duration.ofMillis(400)).timeoutDuration(Duration.ofMillis(50)).build());
        server.expect(ExpectedCount.twice(), requestTo(URL + "AAPL"))
                .andRespond(withSuccess("{\"name\":\"Apple Inc\"}", MediaType.APPLICATION_JSON));
        FinnhubProfileClient client = client(limiters);

        assertThat(client.profile("AAPL")).isPresent();
        assertThat(client.profile("AAPL")).isPresent();
        server.verify();
        assertThat(shared.getMetrics().getAvailablePermissions()).isLessThanOrEqualTo(1);
    }
}
