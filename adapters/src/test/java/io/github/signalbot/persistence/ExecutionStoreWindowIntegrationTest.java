package io.github.signalbot.persistence;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.ExecutionState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs in CI (needs Docker; skipped without it, and CI fails on a skip): the window queries of
 * {@link ExecutionStore} are half-open, {@code from <= resolved_at < to}. Each test uses its own day in 2001, so rows
 * of the other tests never fall into its window. Rows are pushed "now" so the expiry sweeper never sees an old
 * PENDING row; the queries filter on {@code resolved_at} only.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PaperWalletIntegrationTest.FakeFeedConfig.class)
class ExecutionStoreWindowIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    ExecutionStore executionStore;

    @Test
    void latenciesBetweenIncludesFromAndExcludesTo() {
        Instant from = Instant.parse("2001-01-01T00:00:00Z");
        Instant to = Instant.parse("2001-01-02T00:00:00Z");
        filled(from.minusSeconds(1), 300L, "1", "100.00");
        filled(from, 111L, "1", "100.00");
        filled(to, 222L, "1", "100.00");

        assertEquals(List.of(111L), executionStore.latenciesBetween(from, to));
    }

    @Test
    void countInStateBetweenIncludesFromAndExcludesTo() {
        Instant from = Instant.parse("2001-02-01T00:00:00Z");
        Instant to = Instant.parse("2001-02-02T00:00:00Z");
        filled(from.minusSeconds(1), 1L, "1", "100.00");
        filled(from, 1L, "1", "100.00");
        filled(to, 1L, "1", "100.00");
        skipped(from.minusSeconds(1));
        skipped(from);
        skipped(to);

        assertEquals(1, executionStore.countInStateBetween(ExecutionState.FILLED, from, to));
        assertEquals(1, executionStore.countInStateBetween(ExecutionState.SKIPPED, from, to));
    }

    @Test
    void feeTotalsBetweenIncludesFromAndExcludesTo() {
        Instant from = Instant.parse("2001-03-01T00:00:00Z");
        Instant to = Instant.parse("2001-03-02T00:00:00Z");
        filled(from.minusSeconds(1), 1L, "1000", "100.00");
        filled(from, 1L, "7", "100.00");
        filled(to, 1L, "50", "100.00");

        ExecutionStore.FeeTotals totals = executionStore.feeTotalsBetween(from, to);
        assertEquals(0, new BigDecimal("7").compareTo(totals.total()), "total " + totals.total());
        assertEquals(0, new BigDecimal("7").compareTo(totals.perOrder()), "per order " + totals.perOrder());
        assertEquals(0, BigDecimal.ZERO.compareTo(totals.perShare()), "per share " + totals.perShare());
        assertEquals(0, BigDecimal.ZERO.compareTo(totals.percentage()), "percentage " + totals.percentage());
    }

    @Test
    void slippageBetweenIncludesFromAndExcludesTo() {
        Instant from = Instant.parse("2001-04-01T00:00:00Z");
        Instant to = Instant.parse("2001-04-02T00:00:00Z");
        filled(from.minusSeconds(1), 1L, "1", "90.00");
        filled(from, 1L, "1", "101.00");
        filled(to, 1L, "1", "110.00");

        List<ExecutionStore.SlippageRow> rows = executionStore.slippageBetween(from, to);
        assertEquals(1, rows.size(), "rows " + rows);
        assertEquals(Action.BUY, rows.get(0).action());
        assertEquals(0, new BigDecimal("101.00").compareTo(rows.get(0).fillPrice()));
        assertEquals(0, new BigDecimal("100").compareTo(rows.get(0).refPrice()));
    }

    /** A FILLED BUY resolved at {@code resolvedAt}, ref price 100, with a per-order fee of {@code fee} KZT. */
    private void filled(Instant resolvedAt, long latencyMs, String fee, String fillPrice) {
        long id = executionStore.insertPending("MSFT", Action.BUY, ExecutionSource.VERDICT, BigDecimal.ONE,
                null, null, new BigDecimal("100"), Instant.now());
        assertTrue(executionStore.markFilled(id, new BigDecimal(fillPrice), BigDecimal.ONE, resolvedAt, latencyMs));
        BigDecimal f = new BigDecimal(fee);
        executionStore.recordFee(id, new FeeBreakdown(BigDecimal.ZERO, f, BigDecimal.ZERO, f, "us-per-share"));
    }

    private void skipped(Instant resolvedAt) {
        long id = executionStore.insertPending("MSFT", Action.BUY, ExecutionSource.VERDICT, BigDecimal.ONE,
                null, null, new BigDecimal("100"), Instant.now());
        assertTrue(executionStore.markSkipped(id, "window test", resolvedAt));
    }
}
