package io.github.signalbot.fx;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.config.FxSourceProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Fetches the National Bank of Kazakhstan's current official rates (public, no key). Exists only with
 * {@code signalbot.fx.source=nbk}, so fixed rates never open a connection.
 *
 * <p>{@code rates_all.xml} and not {@code get_rates.cfm?fdate=…}: the first states a date with each rate, the second
 * is asked for a date and shows one date for the whole page, which could be the asked one rather than the rate's own,
 * and then an old rate would look fresh.
 */
@Component
@ConditionalOnProperty(prefix = "signalbot.fx", name = "source", havingValue = "nbk")
public class NbkRatesClient {

    /** Short: the read runs on the scheduler thread the exit guard's safety net also uses. */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final RestClient http;

    public NbkRatesClient(FxSourceProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        this.http = RestClient.builder().baseUrl(props.nbkUrl()).requestFactory(factory).build();
    }

    @Retry(name = "nbk")
    @CircuitBreaker(name = "nbk")
    public FxSnapshot fetch() {
        return NbkRatesParser.parse(http.get().retrieve().body(byte[].class));
    }
}
