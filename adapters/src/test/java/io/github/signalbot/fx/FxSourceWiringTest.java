package io.github.signalbot.fx;

import com.sun.net.httpserver.HttpServer;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.FxSourceProperties;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.persistence.PositionStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What {@code signalbot.fx.source} switches on. The "bank" is a server on the loopback that counts its calls. */
class FxSourceWiringTest {

    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer bank;
    private ApplicationContextRunner runner;

    @EnableConfigurationProperties({FxProperties.class, FxSourceProperties.class})
    @Import({FxConverter.class, NbkRatesClient.class, NbkFxRates.class, NbkFxRateJob.class})
    static class Beans {
        @Bean
        FxRateStore store() {
            FxRateStore store = mock(FxRateStore.class);
            when(store.newest(any(), any())).thenReturn(Optional.empty());
            return store;
        }

        @Bean
        PositionStore positions() {
            return mock(PositionStore.class);
        }

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-12-28T13:00:00Z"), ZoneOffset.UTC);
        }
    }

    @BeforeEach
    void startBank() throws IOException {
        byte[] body = NbkRatesParserTest.fixture("rates_all.xml").getBytes(StandardCharsets.UTF_8);
        bank = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        bank.createContext("/", exchange -> {
            calls.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "text/xml; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        bank.start();
        runner = new ApplicationContextRunner().withUserConfiguration(Beans.class).withPropertyValues(
                "signalbot.fx.usd-kzt=525.0", "signalbot.fx.eur-kzt=565.0",
                "signalbot.fx.nbk-url=http://127.0.0.1:" + bank.getAddress().getPort() + "/rates_all.xml");
    }

    @AfterEach
    void stopBank() {
        bank.stop(0);
    }

    @Test
    void byDefaultTheConstantsAreUsedAndNoHttpClientExists() {
        runner.run(context -> {
            assertEquals(new BigDecimal("525.0"), context.getBean(FxConverter.class).rateOf(Ccy.USD));
            assertTrue(context.getBeansOfType(NbkRatesClient.class).isEmpty());
            assertTrue(context.getBeansOfType(NbkFxRateJob.class).isEmpty());
        });
        assertEquals(0, calls.get());
    }

    @Test
    void nbkReadsTheBankAndConvertsWithItsRate() {
        runner.withPropertyValues("signalbot.fx.source=nbk").run(context -> {
            context.getBean(NbkFxRateJob.class).run(null);

            assertEquals(new BigDecimal("456.730000"), context.getBean(FxConverter.class).rateOf(Ccy.USD));
            assertEquals(1, calls.get());
        });
    }

    @Test
    void anUnknownSourceStopsTheStartup() {
        runner.withPropertyValues("signalbot.fx.source=nkb")
                .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSourceThatIsAskedForButNotWiredStopsTheStartup() {
        assertThrows(IllegalStateException.class, () -> new FxConverter(
                new FxProperties(new BigDecimal("525"), new BigDecimal("565")),
                new FxSourceProperties(FxSourceProperties.Source.NBK, 5, "http://unused.test"),
                mock(ObjectProvider.class)));
    }

    @Test
    void aNonPositiveMaximumAgeStopsTheStartup() {
        runner.withPropertyValues("signalbot.fx.max-age-days=0")
                .run(context -> assertNotNull(context.getStartupFailure()));
    }
}
