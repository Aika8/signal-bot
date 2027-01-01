package io.github.signalbot.scan;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.signalbot.application.scan.CompanyProfile;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.market.AlpacaMarketDataFeed;
import io.github.signalbot.persistence.CompanyProfileStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs in CI (needs Docker): the whole scan with its Spring wiring and the real V11 tables. Alpaca, Finnhub and Nasdaq
 * are one HTTP server on this machine; nothing goes out.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"signalbot.scan.enabled=true", "signalbot.scan.cron=-", "signalbot.scan.min-listings=18",
        "signalbot.scan.min-common-stocks=6", "signalbot.alpaca.enabled=true", "signalbot.finnhub.enabled=true",
        "signalbot.watchlist.symbols=", "signalbot.scan.min-returned-share=0.8"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MarketScanIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final LocalDate SESSION = LocalDate.now(ZoneId.of("America/New_York")).minusDays(1);
    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger ASSETS_FAILURES = new AtomicInteger();
    private static volatile int profileStatus = 200;
    private static final HttpServer SERVER = server();

    @DynamicPropertySource
    static void sources(DynamicPropertyRegistry registry) {
        String base = "http://localhost:" + SERVER.getAddress().getPort();
        registry.add("signalbot.alpaca.data-url", () -> base);
        registry.add("signalbot.alpaca.trading-url", () -> base);
        registry.add("signalbot.finnhub.base-url", () -> base);
        registry.add("signalbot.scan.symbol-file-url", () -> base + "/nasdaqtraded.txt");
    }

    /** The live feed would open a WebSocket at startup. */
    @MockitoBean
    AlpacaMarketDataFeed feed;
    @Autowired
    MarketScan scan;
    @Autowired
    CompanyProfileStore profiles;
    @Autowired
    RateLimiterRegistry limiters;
    @Autowired
    JdbcClient db;

    @BeforeEach
    void reset() {
        REQUESTS.clear();
        profileStatus = 200;
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    private static HttpServer server() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", MarketScanIntegrationTest::answer);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery() == null ? "" : exchange.getRequestURI().getRawQuery();
        Map<String, String> params = Arrays.stream(query.split("&")).filter(p -> p.contains("="))
                .collect(Collectors.toMap(p -> p.substring(0, p.indexOf('=')),
                        p -> URLDecoder.decode(p.substring(p.indexOf('=') + 1), StandardCharsets.UTF_8)));
        REQUESTS.add(path + " " + params.getOrDefault("symbol", params.getOrDefault("symbols", "")));
        int status = 200;
        String body;
        switch (path) {
            case "/nasdaqtraded.txt" ->
                    body = Files.readString(Path.of("src/test/resources/nasdaq/nasdaqtraded-sample.txt"));
            case "/v2/calendar" -> body = "[{\"date\":\"" + SESSION + "\"}]";
            case "/v2/assets" -> {
                status = ASSETS_FAILURES.getAndDecrement() > 0 ? 503 : 200;
                body = assets();
            }
            case "/v2/stocks/bars" -> body = bars(params.get("symbols").split(","));
            case "/stock/profile2" -> {
                status = profileStatus;
                body = profile(params.get("symbol"));
            }
            default -> {
                status = 404;
                body = "{}";
            }
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", path.endsWith(".txt") ? "text/plain" : "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String assets() {
        return List.of("A", "AAPL", "AIIA.R", "ARCC", "BABA", "BESS.WS", "BRK.B", "GOOG", "GOOGL", "NVDA", "PLTR",
                        "SPY", "TSM", "V", "XOM", "OTCX").stream()
                .map(s -> "{\"symbol\":\"" + s + "\",\"status\":\"active\",\"tradable\":true,\"exchange\":\""
                        + (s.equals("OTCX") ? "OTC" : "NASDAQ") + "\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** 30 equal bars: ATR% is exactly 3 except for AAPL (1), and A trades too little; PLTR has none. */
    private static String bars(String[] symbols) {
        return Arrays.stream(symbols).filter(s -> !s.equals("PLTR")).map(s -> {
            String high = s.equals("AAPL") ? "100.5" : "101.5";
            String low = s.equals("AAPL") ? "99.5" : "98.5";
            long volume = switch (s) {
                case "A" -> 1_000;
                case "GOOGL" -> 9_000_000;
                case "GOOG" -> 8_000_000;
                default -> 5_000_000;
            };
            StringBuilder sb = new StringBuilder("\"" + s + "\":[");
            for (int i = 29; i >= 0; i--) {
                sb.append("{\"t\":\"").append(SESSION.minusDays(i)).append("T05:00:00Z\",\"o\":100,\"h\":").append(high)
                        .append(",\"l\":").append(low).append(",\"c\":100,\"v\":").append(volume).append('}')
                        .append(i > 0 ? "," : "]");
            }
            return sb.toString();
        }).collect(Collectors.joining(",", "{\"bars\":{", "},\"next_page_token\":null}"));
    }

    private static String profile(String symbol) {
        String industry = switch (symbol) {
            case "GOOG", "GOOGL" -> "Media";
            case "NVDA" -> "Semiconductors";
            case "XOM" -> "Energy";
            case "V" -> "Space Tourism";
            default -> "Financial Services";
        };
        String name = symbol.startsWith("GOOG") ? "Alphabet Inc" : symbol + " Inc";
        return "{\"name\":\"" + name + "\",\"finnhubIndustry\":\"" + industry + "\",\"country\":\"US\"}";
    }

    private List<String> stored(String key, String what) {
        return db.sql("SELECT " + what + " FROM scan_candidate c JOIN scan_run r ON r.id = c.run_id"
                + " WHERE r.run_key = ? ORDER BY c.symbol").param(key).query(String.class).list();
    }

    @Test
    @Order(1)
    void aRefusedProfileFailsTheScanWithAPlainReasonAndIsRecorded() {
        profileStatus = 403;

        ScanRun run = scan.run(ScanTrigger.MANUAL, line -> { });

        assertThat(run.status()).isEqualTo(ScanStatus.FAILED);
        assertThat(run.reason()).contains("HTTP 403").contains("no access to company profiles");
        assertThat(REQUESTS).filteredOn(r -> r.startsWith("/stock/profile2")).as("a refusal is not retried").hasSize(1);
        assertThat(db.sql("SELECT status || ': ' || reason FROM scan_run WHERE run_key = ?").param(run.key())
                .query(String.class).single()).startsWith("FAILED: finnhub/stock-profile2");
        assertThat(stored(run.key(), "c.symbol")).isEmpty();
    }

    @Test
    @Order(2)
    void theScanStoresEveryStockThatPassedPriceAndTurnoverAndRetriesABusySource() {
        ASSETS_FAILURES.set(1);
        // a run a crashed process left behind
        db.sql("INSERT INTO scan_run (run_key, started_by, status, started_at, thresholds)"
                + " VALUES ('left', 'CRON', 'RUNNING', now(), '{}')").update();

        ScanRun run = scan.run(ScanTrigger.MANUAL, line -> { });

        assertThat(run.reason()).isNull();
        assertThat(run.shortlist()).extracting(ScanCandidate::symbol).containsExactly("GOOGL", "BRK.B", "NVDA", "XOM");
        assertThat(REQUESTS).filteredOn(r -> r.startsWith("/v2/assets")).as("503, then the retry").hasSize(2);
        assertThat(stored(run.key(), "c.symbol || ' ' || c.stage || ' ' || c.shortlisted")).containsExactly(
                "AAPL ATR false", "BRK.B SHORTLISTED true", "GOOG COMPANY false", "GOOGL SHORTLISTED true",
                "NVDA SHORTLISTED true", "PLTR BARS false", "V SECTOR false", "XOM SHORTLISTED true");
        assertThat(stored(run.key(), "c.reason")).contains("same company as GOOGL", "unknown sector: Space Tourism");
        Map<String, Object> row = db.sql("""
                SELECT status, session_date::text AS session, spy_close::int AS spy, total_kzt::int AS total,
                       counts->>'TURNOVER' AS turnover, counts->'EXCLUDED'->>'DEPOSITARY_RECEIPT' AS receipts,
                       thresholds->>'perSector' AS per_sector
                FROM scan_run WHERE run_key = ?""").param(run.key()).query().singleRow();
        assertThat(row).containsEntry("status", "DONE").containsEntry("session", SESSION.toString())
                .containsEntry("spy", 100).containsEntry("total", 1_000_000).containsEntry("turnover", "1")
                .containsEntry("receipts", "2").containsEntry("per_sector", "3");
        Map<String, Object> nvda = db.sql("""
                SELECT c.sector, c.atr_pct::text AS atr_pct, c.quantity, c.one_r_kzt::int AS one_r,
                       c.one_share_risk_kzt < c.one_r_kzt AS fits
                FROM scan_candidate c JOIN scan_run r ON r.id = c.run_id WHERE r.run_key = ? AND c.symbol = 'NVDA'""")
                .param(run.key()).query().singleRow();
        assertThat(nvda).containsEntry("sector", "TECHNOLOGY").containsEntry("atr_pct", "3.00")
                .containsEntry("one_r", 10_000).containsEntry("fits", true);
        assertThat((Long) nvda.get("quantity")).isPositive();
        assertThat(db.sql("SELECT reason FROM scan_run WHERE run_key = 'left'").query(String.class).single())
                .contains("interrupted");
    }

    @Test
    @Order(3)
    void theNextScanTakesTheProfilesFromTheCache() {
        ScanRun run = scan.run(ScanTrigger.CRON, line -> { });

        assertThat(run.shortlist()).hasSize(4);
        assertThat(REQUESTS).noneMatch(r -> r.startsWith("/stock/profile2"));
    }

    @Test
    @Order(4)
    void anOldProfileIsNotUsedAndANewOneReplacesIt() {
        Instant now = Instant.now();
        profiles.save(new CompanyProfile("OLD", "Old Inc", "Energy", "US"), now.minusSeconds(100));

        assertThat(profiles.fetchedAfter(now.minusSeconds(99))).doesNotContainKey("OLD");
        profiles.save(new CompanyProfile("OLD", "New Inc", "Energy", "US"), now);
        assertThat(profiles.fetchedAfter(now.minusSeconds(99)).get("OLD").name()).isEqualTo("New Inc");
    }

    @Test
    @Order(5)
    void theScanIsPacedBelowTheProvidersLimitsSoLivePollingKeepsAShare() {
        assertThat(perMinute("finnhub-scan")).isLessThanOrEqualTo(40);
        assertThat(perMinute("alpaca-scan")).isLessThanOrEqualTo(120);
        assertThat(limiters.rateLimiter("finnhub").getRateLimiterConfig().getLimitForPeriod()).isEqualTo(60);
    }

    private long perMinute(String limiter) {
        var config = limiters.rateLimiter(limiter).getRateLimiterConfig();
        return config.getLimitForPeriod() * 60L / config.getLimitRefreshPeriod().toSeconds();
    }
}
