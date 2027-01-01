package io.github.signalbot.screen.backtest;

import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** D-017 moved the loader's requests to a class shared with the market scan: they are still retried as a bean. */
class HistoryLoaderRequestsRetryTest {

    @Test
    void aFailedRequestIsRetriedThroughTheProxy() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://alpaca.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(containsString("/v2/assets"))).andRespond(withServerError());
        server.expect(requestTo(containsString("/v2/assets")))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        RestClient client = builder.build();

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AopAutoConfiguration.class, RetryAutoConfiguration.class))
                .withPropertyValues("resilience4j.retry.instances.alpaca.max-attempts=2",
                        "resilience4j.retry.instances.alpaca.wait-duration=1ms")
                .withBean(HistoryLoader.AlpacaRequests.class, () -> new HistoryLoader.AlpacaRequests(client, client))
                .run(context -> assertThat(context.getBean(HistoryLoader.AlpacaRequests.class).assets()).isEmpty());
        server.verify();
    }
}
