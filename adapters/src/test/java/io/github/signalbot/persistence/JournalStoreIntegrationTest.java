package io.github.signalbot.persistence;

import io.github.signalbot.application.review.JournalEntry;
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
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs in CI (needs Docker; skipped without it, and CI fails on a skip): the journal query (SB-602) over rows
 * written straight into {@code decisions}, {@code executions} and {@code paper_trade}. Each test uses its own symbol,
 * since the container is shared by the class.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PaperWalletIntegrationTest.FakeFeedConfig.class)
class JournalStoreIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    JournalStore journal;
    @Autowired
    JdbcClient db;

    @Test
    void buyGetsTheLatestBuyRationaleAtOrBeforePushAndAVerdictSellClosesIt() {
        decision("AAPL", "BUY", "old reason", T0.minusSeconds(3600));
        decision("AAPL", "BUY", "fresh reason", T0.minusSeconds(120));
        // newer than the right decision and still before pushed_at: only the symbol and BUY filters skip them
        decision("AAPL", "SELL", "a sell is not a buy reason", T0.minusSeconds(60));
        decision("MSFT", "BUY", "other symbol", T0.minusSeconds(30));
        decision("AAPL", "BUY", "too late", T0.plusSeconds(1));
        long buy = execution("AAPL", "BUY", "VERDICT", "100", "95", "CLAUDE", null, T0);
        trade(buy, "AAPL", "BUY", "10", "100", null, T0.plusSeconds(10));
        long sell = execution("AAPL", "SELL", "VERDICT", "110", null, null, null, T0.plusSeconds(86_400));
        trade(sell, "AAPL", "SELL", "10", "110", "1.5000", T0.plusSeconds(86_410));

        JournalEntry e = only("AAPL");

        assertEquals("fresh reason", e.reason());
        assertEquals(LocalDate.of(2026, 12, 1), e.entered());
        assertEquals(0, e.entryPrice().compareTo(new BigDecimal("100")));
        assertEquals(0, e.stop().compareTo(new BigDecimal("95")));
        assertEquals("claude", e.stopSource());
        assertEquals(LocalDate.of(2026, 12, 2), e.exited());
        assertEquals(0, e.exitPrice().compareTo(new BigDecimal("110")));
        assertEquals("verdict", e.exitKind());
        assertEquals(0, e.resultR().compareTo(new BigDecimal("1.5")));
    }

    @Test
    void aBuyDecisionExactlyAtPushedAtIsTheReason() {
        decision("META", "BUY", "earlier reason", T0.minusSeconds(60));
        decision("META", "BUY", "reason at the push", T0);
        long buy = execution("META", "BUY", "VERDICT", "300", "290", "CLAUDE", null, T0);
        trade(buy, "META", "BUY", "2", "300", null, T0.plusSeconds(5));

        assertEquals("reason at the push", only("META").reason());
    }

    @Test
    void exitWithALimitPriceIsATrail() {
        long buy = execution("NVDA", "BUY", "VERDICT", "50", "45", "ATR", null, T0);
        trade(buy, "NVDA", "BUY", "4", "50", null, T0.plusSeconds(5));
        long sell = execution("NVDA", "SELL", "EXIT", "60", null, null, "59.5", T0.plusSeconds(7200));
        trade(sell, "NVDA", "SELL", "4", "60", "2.0000", T0.plusSeconds(7205));

        JournalEntry e = only("NVDA");

        assertEquals("trail", e.exitKind());
        assertEquals("atr", e.stopSource());
        assertEquals(0, e.exitPrice().compareTo(new BigDecimal("60")));
        assertEquals(0, e.resultR().compareTo(new BigDecimal("2")));
    }

    @Test
    void exitWithoutALimitPriceIsAStop() {
        long buy = execution("AMD", "BUY", "VERDICT", "80", "76", "CLAUDE", null, T0);
        trade(buy, "AMD", "BUY", "5", "80", null, T0.plusSeconds(5));
        long sell = execution("AMD", "SELL", "EXIT", "76", null, null, null, T0.plusSeconds(3600));
        trade(sell, "AMD", "SELL", "5", "76", "-1.0000", T0.plusSeconds(3605));

        JournalEntry e = only("AMD");

        assertEquals("stop", e.exitKind());
        assertEquals(0, e.resultR().compareTo(new BigDecimal("-1")));
    }

    @Test
    void executionWithoutAMatchingDecisionHasNoReasonAndStaysOpen() {
        decision("TSLA", "BUY", "after the push", T0.plusSeconds(60));
        long buy = execution("TSLA", "BUY", "VERDICT", "200", null, null, null, T0);
        trade(buy, "TSLA", "BUY", "1", "200", null, T0.plusSeconds(5));

        JournalEntry e = only("TSLA");

        assertNull(e.reason());
        assertNull(e.stop());
        assertTrue(e.isOpen());
    }

    private JournalEntry only(String symbol) {
        List<JournalEntry> entries = journal.entries().stream().filter(e -> e.symbol().equals(symbol)).toList();
        assertEquals(1, entries.size(), "one trade of " + symbol);
        return entries.get(0);
    }

    private void decision(String symbol, String action, String rationale, Instant createdAt) {
        String text = "Here is my verdict: {\"action\":\"" + action + "\",\"quantity\":1,\"confidence\":0.8,"
                + "\"rationale\":\"" + rationale + "\"}";
        db.sql("""
                        INSERT INTO decisions (symbol, trigger_reason, request, response, action, created_at)
                        VALUES (:symbol, 'test', CAST('{}' AS jsonb), jsonb_build_object('text', CAST(:text AS text)),
                                :action, :at)
                        """)
                .param("symbol", symbol).param("text", text).param("action", action)
                .param("at", Timestamp.from(createdAt))
                .update();
    }

    private long execution(String symbol, String action, String source, String fillPrice, String stop,
                           String stopSource, String limitPrice, Instant pushedAt) {
        return db.sql("""
                        INSERT INTO executions (symbol, action, source, quantity, stop, state, fill_price,
                                                pushed_at, resolved_at, stop_source, limit_price)
                        VALUES (:symbol, :action, :source, 1, :stop, 'FILLED', :fill, :pushed, :pushed,
                                :stopSource, :limit)
                        RETURNING id
                        """)
                .param("symbol", symbol).param("action", action).param("source", source)
                .param("stop", stop == null ? null : new BigDecimal(stop), java.sql.Types.NUMERIC)
                .param("fill", new BigDecimal(fillPrice))
                .param("pushed", Timestamp.from(pushedAt))
                .param("stopSource", stopSource, java.sql.Types.VARCHAR)
                .param("limit", limitPrice == null ? null : new BigDecimal(limitPrice), java.sql.Types.NUMERIC)
                .query(Long.class).single();
    }

    private void trade(long executionId, String symbol, String action, String quantity, String price,
                       String resultR, Instant filledAt) {
        db.sql("""
                        INSERT INTO paper_trade (sec_code, action, quantity, fill_price, notional, currency,
                                                 filled_at, execution_id, result_r)
                        VALUES (:symbol, :action, :qty, :price, 0, 'USD', :at, :execution, :r)
                        """)
                .param("symbol", symbol).param("action", action).param("qty", new BigDecimal(quantity))
                .param("price", new BigDecimal(price)).param("at", Timestamp.from(filledAt))
                .param("execution", executionId)
                .param("r", resultR == null ? null : new BigDecimal(resultR), java.sql.Types.NUMERIC)
                .update();
    }
}
