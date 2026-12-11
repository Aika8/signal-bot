package io.github.signalbot.config;

import io.github.signalbot.news.FinnhubEarningsCalendar;
import io.github.signalbot.news.FinnhubEarningsMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * "Finnhub enabled" means one thing: {@link FinnhubProperties#enabled()} is true exactly when the
 * {@link FinnhubEarningsCalendar} bean exists. Values Spring would bind as {@code true} but
 * {@code @ConditionalOnProperty(havingValue = "true")} would not ({@code 1}, {@code yes}, {@code on}) stop the start
 * with a message naming the property.
 */
class FinnhubEnabledBindingTest {

    private static final String PROPERTY = "signalbot.finnhub.enabled";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(FinnhubWiring.class)
            .withPropertyValues("signalbot.finnhub.token=fixture", "signalbot.finnhub.base-url=http://localhost:1");

    @ParameterizedTest
    @ValueSource(strings = {"1", "yes", "on", "0", "no", "off", "enabled", "tru"})
    void anythingButTrueOrFalseStopsTheStart(String value) {
        runner.withPropertyValues(PROPERTY + "=" + value).run(context -> {
            assertNotNull(context.getStartupFailure(), "context should refuse '" + value + "'");
            assertTrue(causeChainMentions(context.getStartupFailure(), PROPERTY),
                    "failure should name " + PROPERTY + ": " + context.getStartupFailure());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "True"})
    void trueMeansCalendarPresent(String value) {
        runner.withPropertyValues(PROPERTY + "=" + value).run(context -> {
            assertNotNull(context.getBean(FinnhubEarningsCalendar.class));
            assertTrue(context.getBean(FinnhubProperties.class).enabled());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", ""})
    void falseMeansNoCalendar(String value) {
        runner.withPropertyValues(PROPERTY + "=" + value).run(context -> {
            assertEquals(0, context.getBeansOfType(FinnhubEarningsCalendar.class).size());
            assertFalse(context.getBean(FinnhubProperties.class).enabled());
        });
    }

    @Test
    void missingMeansOffAndNoCalendar() {
        runner.run(context -> {
            assertEquals(0, context.getBeansOfType(FinnhubEarningsCalendar.class).size());
            assertFalse(context.getBean(FinnhubProperties.class).enabled());
        });
    }

    @Test
    void codeCanStillBuildPropertiesFromABoolean() {
        assertTrue(new FinnhubProperties(true, null, null).enabled());
        assertFalse(new FinnhubProperties(false, null, null).enabled());
    }

    private static boolean causeChainMentions(Throwable t, String text) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c.getMessage() != null && c.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(FinnhubProperties.class)
    @Import({FinnhubEarningsCalendar.class, FinnhubEarningsMapper.class})
    static class FinnhubWiring {
        @Bean
        RestClient finnhubRestClient() {
            return RestClient.create("http://localhost:1"); // never called: the test only checks wiring
        }
    }
}
