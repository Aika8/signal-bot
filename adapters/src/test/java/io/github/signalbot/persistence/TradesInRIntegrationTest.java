package io.github.signalbot.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs in CI (needs Docker; skipped without it, and CI fails on a skip): the SQL behind
 * {@link TradeQueryStore#closedResultsR()} and {@link TradeQueryStore#closedWithoutRCount()} against Postgres
 * (SB-016, issue #36). Every SELL here closes its symbol's position on its own, so a position's result in R is that
 * SELL's {@code result_r}. The rows are written straight into {@code paper_trade}, so only the read side is tested.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PaperWalletIntegrationTest.FakeFeedConfig.class)
class TradesInRIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    TradeQueryStore tradeQuery;
    @Autowired
    JdbcClient db;

    @Test
    void onlySellsCountAndOnlySellsWithoutRAreCountedAsSuch() {
        trade(0, "AAPL", "BUY", "10", null);
        trade(1, "AAPL", "SELL", "10", "1.5000");
        trade(2, "MSFT", "BUY", "5", null);
        trade(3, "MSFT", "SELL", "5", null);
        trade(4, "NVDA", "BUY", "3", null);
        trade(5, "NVDA", "SELL", "3", "-1.0000");
        trade(6, "AMZN", "BUY", "2", null);
        trade(7, "AMZN", "SELL", "2", null);
        // An open position: its BUY has no result in R and counts in neither query.
        trade(8, "TSLA", "BUY", "7", null);

        assertEquals(List.of(new BigDecimal("1.5000"), new BigDecimal("-1.0000")), tradeQuery.closedResultsR());
        assertEquals(2L, tradeQuery.closedWithoutRCount());
    }

    /** One {@code paper_trade} row, {@code minutes} after {@link #T0}; {@code resultR} null means no result in R. */
    private void trade(int minutes, String symbol, String action, String quantity, String resultR) {
        BigDecimal qty = new BigDecimal(quantity);
        BigDecimal price = new BigDecimal("100");
        db.sql("""
                        INSERT INTO paper_trade (sec_code, action, quantity, fill_price, notional, currency, filled_at,
                                                 result_r)
                        VALUES (:symbol, :action, :quantity, :price, :notional, 'USD', :filledAt, :resultR)
                        """)
                .param("symbol", symbol)
                .param("action", action)
                .param("quantity", qty)
                .param("price", price)
                .param("notional", qty.multiply(price))
                .param("filledAt", Timestamp.from(T0.plusSeconds(60L * minutes)))
                .param("resultR", resultR == null ? null : new BigDecimal(resultR), java.sql.Types.NUMERIC)
                .update();
    }
}
