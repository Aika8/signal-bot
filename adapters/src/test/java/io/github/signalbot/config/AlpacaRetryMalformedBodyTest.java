package io.github.signalbot.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * AUTO-20261219-2 (replaces SB-955, issue #467): the {@code alpaca} retry instance in {@code application.yml} ignores
 * {@code SourceFailureException} (a malformed body is not transient), exactly like {@code finnhub}.
 */
class AlpacaRetryMalformedBodyTest {

    private static final String SOURCE_FAILURE = "io.github.signalbot.domain.port.SourceFailureException";

    private static PropertySource<?> applicationYml() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml"));
        assertEquals(1, sources.size(), "application.yml has one document");
        return sources.get(0);
    }

    private static String ignored(PropertySource<?> yml, String instance, int index) {
        Object value = yml.getProperty("resilience4j.retry.instances." + instance + ".ignore-exceptions[" + index + "]");
        return value == null ? null : value.toString();
    }

    @Test
    void alpacaRetryIgnoresSourceFailureExceptionLikeFinnhub() throws IOException {
        PropertySource<?> yml = applicationYml();

        assertEquals(SOURCE_FAILURE, ignored(yml, "finnhub", 0));
        assertEquals(SOURCE_FAILURE, ignored(yml, "alpaca", 0));
        assertNull(ignored(yml, "alpaca", 1), "only SourceFailureException is ignored");
    }

    @Test
    void alpacaRetryStillRetriesOtherFailures() throws IOException {
        PropertySource<?> yml = applicationYml();

        assertEquals("3", yml.getProperty("resilience4j.retry.instances.alpaca.max-attempts").toString());
        assertNull(yml.getProperty("resilience4j.retry.instances.alpaca.retry-exceptions[0]"),
                "no retry-exceptions whitelist: every other exception, RestClientException included, is retried");
    }
}
