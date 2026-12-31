package io.github.signalbot.persistence;

import com.sun.net.httpserver.HttpServer;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxSourceProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.fx.FxRateStore;
import io.github.signalbot.fx.FxSnapshot;
import io.github.signalbot.fx.NbkFxRates;
import io.github.signalbot.fx.NbkRatesClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClientException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The whole service with {@code signalbot.fx.source=nbk} against a loopback server that plays the bank (needs Docker).
 * "Now" is Monday 28 December 2026, 18:00 in Almaty, the day of the fixture.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"signalbot.fx.source=nbk", "signalbot.paper.fee-per-share-usd=0.15"})
@Import({PaperWalletIntegrationTest.FakeFeedConfig.class, FxRatesIntegrationTest.FixedClock.class})
class FxRatesIntegrationTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 28);
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-28T13:00:00Z"), ZoneOffset.UTC);
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static volatile int status = 200;
    private static volatile byte[] body;
    private static HttpServer bank;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock mondayEvening() {
            return NOW;
        }
    }

    @DynamicPropertySource
    static void bank(DynamicPropertyRegistry registry) throws IOException {
        body = fixture();
        bank = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        bank.createContext("/", exchange -> {
            CALLS.incrementAndGet();
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        bank.start();
        registry.add("signalbot.fx.nbk-url", () -> "http://127.0.0.1:" + bank.getAddress().getPort() + "/r.xml");
    }

    @AfterAll
    static void stopBank() {
        bank.stop(0);
    }

    @Autowired
    FxConverter fx;
    @Autowired
    FxRateStore store;
    @Autowired
    NbkRatesClient client;
    @Autowired
    NbkFxRates rates;
    @Autowired
    FxSourceProperties props;
    @Autowired
    PaperWallet paperWallet;
    @Autowired
    JdbcClient db;

    private static byte[] fixture() throws IOException {
        try (InputStream in = FxRatesIntegrationTest.class.getResourceAsStream("/nbk/rates_all.xml")) {
            return in.readAllBytes();
        }
    }

    @BeforeEach
    void bankIsUp() throws IOException {
        status = 200;
        body = fixture();
        db.sql("DELETE FROM fx_rates").update();
        rates.refresh();
        CALLS.set(0);
    }

    @Test
    void theRateIsSavedPerCurrencyOnceADay() {
        rates.refresh();

        List<Map<String, Object>> rows = db.sql("""
                        SELECT currency, rate, source, rate_date::text AS day FROM fx_rates ORDER BY currency
                        """).query().listOfRows();
        assertEquals(2, rows.size());
        assertEquals("EUR", rows.get(0).get("currency"));
        assertEquals(new BigDecimal("456.730000"), rows.get(1).get("rate"));
        assertEquals("NBK", rows.get(1).get("source"));
        assertEquals("2026-12-28", rows.get(1).get("day"));
    }

    @Test
    void aTradeStoresTheRateItWasBookedWith() {
        paperWallet.applyAt(new Verdict("AAPL", Action.BUY, BigDecimal.TEN, null, null, null, 0.9, "test",
                NOW.instant().plusSeconds(300)), new BigDecimal("100"));

        Map<String, Object> trade = db.sql("""
                        SELECT notional, fee, fx_rate, fx_date::text AS day, fx_source FROM paper_trade
                        WHERE sec_code = 'AAPL'
                        """).query().singleRow();
        assertEquals(new BigDecimal("456.730000"), trade.get("fx_rate"));
        assertEquals("2026-12-28", trade.get("day"));
        assertEquals("NBK", trade.get("fx_source"));
        assertEquals(new BigDecimal("456730.0000"), trade.get("notional"));
        assertEquals(new BigDecimal("1141.8250"), trade.get("fee")); // (0.15 × 10 + 1.00) × 456.73
    }

    @Test
    void aTradeWithoutARateKeepsTheColumnsNull() {
        long id = new LedgerStore(db).insertTrade(new LedgerStore.TradeRecord("OLD", Action.BUY, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, Ccy.USD, "OLD",
                NOW.instant(), null));

        assertEquals(1L, db.sql("""
                        SELECT COUNT(*) FROM paper_trade
                        WHERE id = :id AND fx_rate IS NULL AND fx_date IS NULL AND fx_source IS NULL
                        """).param("id", id).query(Long.class).single());
    }

    @Test
    void aRestartWhileTheBankIsDownContinuesWithTheSavedRate() {
        status = 503;
        NbkFxRates restarted = new NbkFxRates(client, store, props, NOW);
        ReflectionTestUtils.invokeMethod(restarted, "loadSaved");

        assertThrows(RestClientException.class, restarted::refresh);

        assertEquals(new FxSnapshot(new BigDecimal("456.730000"), new BigDecimal("488.520000"), MONDAY, "NBK"),
                restarted.current());
    }

    @Test
    void anEmptyTableAndAFailedReadLeaveNoRate() {
        db.sql("DELETE FROM fx_rates").update();
        status = 503;
        NbkFxRates restarted = new NbkFxRates(client, store, props, NOW);
        ReflectionTestUtils.invokeMethod(restarted, "loadSaved");
        assertThrows(RestClientException.class, restarted::refresh);

        assertThrows(SourceFailureException.class, restarted::current);
    }

    @Test
    void theNewestUsableDayIsLoaded() {
        store.save(new FxSnapshot(new BigDecimal("450"), new BigDecimal("480"), MONDAY.minusDays(3), "NBK"),
                NOW.instant());
        store.save(new FxSnapshot(new BigDecimal("999"), new BigDecimal("999"), MONDAY.plusDays(1), "NBK"),
                NOW.instant());
        db.sql("INSERT INTO fx_rates (currency, rate_date, rate, source, fetched_at) "
                + "VALUES ('USD', DATE '2026-12-27', 1, 'NBK', now())").update();

        assertEquals(MONDAY, store.newest("NBK", MONDAY).orElseThrow().date());
        // The 27th has no EUR, so before Monday the last complete day is Friday the 25th.
        assertEquals(MONDAY.minusDays(3), store.newest("NBK", MONDAY.minusDays(1)).orElseThrow().date());
        assertEquals(Optional.empty(), store.newest("OTHER", MONDAY));
    }

    @Test
    void anHttpErrorIsRetriedAMalformedBodyIsNot() {
        status = 503;
        assertThrows(RestClientException.class, client::fetch);
        assertEquals(2, CALLS.get());

        status = 200;
        body = "<html>maintenance</html>".getBytes(StandardCharsets.UTF_8);
        CALLS.set(0);
        assertThrows(SourceFailureException.class, client::fetch);
        assertEquals(1, CALLS.get());
    }

    @Test
    void theServiceStartedAndConvertsWithTheOfficialRate() {
        assertEquals(new BigDecimal("456.730000"), fx.rateOf(Ccy.USD));
        assertTrue(fx.staleReason().isEmpty());
    }
}
