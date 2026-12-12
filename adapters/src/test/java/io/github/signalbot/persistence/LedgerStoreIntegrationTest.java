package io.github.signalbot.persistence;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.persistence.LedgerStore.TradeRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Runs in CI (needs Docker; skipped without it, and CI fails on a skip): what {@link LedgerStore} and
 * {@link DailyPnlStore} do against the real schema (V1, V6).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PaperWalletIntegrationTest.FakeFeedConfig.class)
class LedgerStoreIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    LedgerStore ledger;
    @Autowired
    DailyPnlStore dailyPnl;
    @Autowired
    ExecutionStore executionStore;
    @Autowired
    PaperWallet paperWallet;
    @Autowired
    PaperWalletIntegrationTest.FakeMarketDataFeed feed;
    @Autowired
    JdbcClient db;

    // Dates far from today, so the paper-wallet test below (which books on today's date) cannot touch them.
    private static final LocalDate DAY_ONE = LocalDate.of(2020, 3, 2);
    private static final LocalDate DAY_TWO = LocalDate.of(2020, 3, 3);
    private static final LocalDate DAY_WITHOUT_ROW = LocalDate.of(2020, 3, 4);

    @Test
    void realizedPnlOfOneDateAccumulatesAndAnotherDateGetsItsOwnRow() {
        ledger.addRealizedPnl(DAY_ONE, new BigDecimal("1500.2500"));
        ledger.addRealizedPnl(DAY_ONE, new BigDecimal("-400.0000"));
        ledger.addRealizedPnl(DAY_TWO, new BigDecimal("75.5000"));

        assertEquals(0, dailyPnl.realizedOn(DAY_ONE).compareTo(new BigDecimal("1100.2500")));
        assertEquals(0, dailyPnl.realizedOn(DAY_TWO).compareTo(new BigDecimal("75.5000")));
        assertEquals(1L, rowsOn(DAY_ONE));
        assertEquals(1L, rowsOn(DAY_TWO));
    }

    @Test
    void realizedOnADayWithoutARowIsZero() {
        assertEquals(0L, rowsOn(DAY_WITHOUT_ROW));
        assertEquals(0, dailyPnl.realizedOn(DAY_WITHOUT_ROW).compareTo(BigDecimal.ZERO));
    }

    @Test
    void secondTradeWithTheSameExecutionIdIsRefused() {
        long executionId = executionStore.insertPending("NVDA", Action.BUY, ExecutionSource.VERDICT,
                BigDecimal.ONE, null, null, new BigDecimal("100"), Instant.now());

        ledger.insertTrade(trade("NVDA", executionId));

        assertThrows(DataIntegrityViolationException.class, () -> ledger.insertTrade(trade("NVDA", executionId)));
        assertEquals(1L, db.sql("SELECT COUNT(*) FROM paper_trade WHERE execution_id = :id")
                .param("id", executionId).query(Long.class).single());
    }

    @Test
    void tradesWithoutExecutionIdAreNotRefused() {
        ledger.insertTrade(trade("AMD", null));
        ledger.insertTrade(trade("AMD", null));

        assertEquals(2L, db.sql("SELECT COUNT(*) FROM paper_trade WHERE sec_code = 'AMD'")
                .query(Long.class).single());
    }

    @Test
    void accruedTaxRowPointsAtItsTrade() {
        long tradeId = ledger.insertTrade(trade("TSLA", null));

        ledger.accrueTax(tradeId, new BigDecimal("21000.0000"), new BigDecimal("2100.0000"));

        assertEquals(0, db.sql("SELECT tax_amount FROM tax_ledger WHERE trade_id = :id")
                .param("id", tradeId).query(BigDecimal.class).single().compareTo(new BigDecimal("2100.0000")));
    }

    @Test
    void losingSellBooksNoTaxRow() {
        feed.set("MSFT", new BigDecimal("100"));
        paperWallet.apply(verdict(Action.BUY, "MSFT"));
        feed.set("MSFT", new BigDecimal("90"));
        paperWallet.apply(verdict(Action.SELL, "MSFT"));

        assertEquals(1L, db.sql("SELECT COUNT(*) FROM paper_trade WHERE sec_code = 'MSFT' AND action = 'SELL'")
                .query(Long.class).single());
        assertEquals(0L, db.sql("""
                        SELECT COUNT(*) FROM tax_ledger t JOIN paper_trade p ON p.id = t.trade_id
                        WHERE p.sec_code = 'MSFT'
                        """)
                .query(Long.class).single());
    }

    private long rowsOn(LocalDate day) {
        return db.sql("SELECT COUNT(*) FROM daily_pnl WHERE trade_date = :day")
                .param("day", java.sql.Date.valueOf(day)).query(Long.class).single();
    }

    private static TradeRecord trade(String symbol, Long executionId) {
        return new TradeRecord(symbol, Action.BUY, BigDecimal.ONE, new BigDecimal("100"),
                new BigDecimal("525.0000"), new BigDecimal("52500.0000"), BigDecimal.ZERO, BigDecimal.ZERO,
                Ccy.USD, symbol, Instant.now(), executionId);
    }

    private static Verdict verdict(Action action, String symbol) {
        return new Verdict(symbol, action, BigDecimal.ONE, null, null, null,
                0.9, "integration test", Instant.now().plusSeconds(300));
    }
}
