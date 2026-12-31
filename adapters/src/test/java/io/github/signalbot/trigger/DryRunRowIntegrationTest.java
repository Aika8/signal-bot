package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.decision.ClaudeClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D-014 with the shipped defaults (dry run on, Claude off); needs Docker, CI fails on a skip. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"signalbot.trigger.dry-run=true", "signalbot.claude.enabled=false"})
class DryRunRowIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    SignalDispatcher dispatcher;
    @Autowired
    ApplicationContext context;
    @Autowired
    JdbcClient db;

    @Test
    void aRowWithAnEstimateIsWrittenAndThereIsNoClaudeClientAtAll() {
        assertEquals(0, context.getBeanNamesForType(ClaudeClient.class).length);
        dispatcher.dispatch(new TriggerSignal("AAPL", TriggerType.NEWS, "a headline", Instant.now()));

        Map<String, Object> row = db.sql("SELECT * FROM claude_calls").query().singleRow();
        assertEquals("DRY_RUN", row.get("status"));
        assertEquals("AAPL", row.get("symbol"));
        assertNotNull(row.get("input_tokens"));
        assertTrue(((BigDecimal) row.get("estimated_usd")).compareTo(new BigDecimal("0.024")) > 0,
                "1,200 output tokens alone cost 0.024 USD: " + row);
        assertEquals(false, row.get("cap_would_stop"));
    }
}
