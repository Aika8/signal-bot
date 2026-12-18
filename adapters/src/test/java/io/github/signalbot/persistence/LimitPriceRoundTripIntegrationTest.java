package io.github.signalbot.persistence;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Runs in CI (needs Docker; skipped without it, and CI fails on a skip): the suggested limit of a trailing exit
 * (V7 {@code executions.limit_price}, D-004) is written by {@code insertPending} and read back by {@code find} (#33).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PaperWalletIntegrationTest.FakeFeedConfig.class)
class LimitPriceRoundTripIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    ExecutionStore executionStore;

    private long insertExit(String symbol, BigDecimal limitPrice) {
        return executionStore.insertPending(symbol, Action.SELL, ExecutionSource.EXIT, new BigDecimal("4"),
                null, null, new BigDecimal("110.00"), Instant.now(), null, limitPrice);
    }

    @Test
    void executionInsertedWithALimitReadsBackTheSameLimit() {
        long id = insertExit("AAPL", new BigDecimal("109.80"));

        ExecutionRow row = executionStore.find(id).orElseThrow();

        // NUMERIC(20, 6) keeps six decimals: the exact value and scale come back.
        assertEquals(new BigDecimal("109.800000"), row.limitPrice());
    }

    @Test
    void executionInsertedWithoutALimitReadsBackNull() {
        long id = insertExit("MSFT", null);

        ExecutionRow row = executionStore.find(id).orElseThrow();

        assertNull(row.limitPrice());
    }
}
