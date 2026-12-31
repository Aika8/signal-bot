package io.github.signalbot.decision;

import com.anthropic.client.AnthropicClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionGateway;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.review.ClaudeReviewer;
import io.github.signalbot.trigger.ExitGuardHandler;
import io.github.signalbot.trigger.LiveDecisionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * D-014 through the whole application: the real beans, retry, circuit breaker, prices and SDK client, a real
 * PostgreSQL (needs Docker; CI fails on a skip) and a local server in the place of the Claude API.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "signalbot.claude.enabled=true",
        "resilience4j.retry.instances.claude.wait-duration=5ms"})
class ClaudeCapEndToEndIntegrationTest {

    private static final String HOLD =
            "{\"action\":\"HOLD\",\"quantity\":0,\"confidence\":0.3,\"whatChanged\":\"nothing\"}";
    private static final FakeClaudeServer API = new FakeClaudeServer();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @TestBean
    AnthropicClient anthropicClient;
    @MockitoBean
    Notifier notifier;
    @MockitoBean
    ExecutionGateway gateway;

    @Autowired
    ClaudeClient claude;
    @Autowired
    ClaudeReviewer reviewer;
    @Autowired
    LiveDecisionHandler liveHandler;
    @Autowired
    ExitGuardHandler exitHandler;
    @Autowired
    PaperWallet wallet;
    @Autowired
    ExecutionStore executions;
    @Autowired
    CircuitBreakerRegistry breakers;
    @Autowired
    JdbcClient db;

    static AnthropicClient anthropicClient() {
        return API.client();
    }

    @AfterAll
    static void stopServer() {
        API.close();
    }

    @BeforeEach
    void clean() {
        API.reset();
        breaker().reset();
        for (String table : List.of("claude_calls", "claude_budgets", "decisions", "executions",
                "paper_position")) {
            db.sql("DELETE FROM " + table).update();
        }
        when(notifier.deliver(any(), any())).thenReturn(true);
    }

    private CircuitBreaker breaker() {
        return breakers.circuitBreaker("claude");
    }

    private List<String> statuses() {
        return db.sql("SELECT status FROM claude_calls ORDER BY id").query(String.class).list();
    }

    private void spendTheWholeDay() {
        db.sql("""
                        INSERT INTO claude_calls (bucket, budget_key, purpose, model, status, reserved_usd, actual_usd,
                                                  created_at)
                        VALUES ('SIGNALS', to_char(now() AT TIME ZONE 'America/New_York', 'YYYY-MM-DD'), 'VERDICT',
                                'claude-opus-5-5', 'SETTLED', 1, 0.999, now())
                        """).update();
    }

    private static TriggerSignal trigger(String symbol) {
        return new TriggerSignal(symbol, TriggerType.NEWS, "news on " + symbol, Instant.now());
    }

    private static ClaudeRequest request() {
        return ClaudeRequest.review("system", "user");
    }

    @Test
    void anAnswerIsSettledWithItsRealUsageAtTheConfiguredPrices() {
        API.answers("fine", "end_turn", 1500, 900);
        assertEquals("fine", claude.complete(request()));

        Map<String, Object> row = db.sql("SELECT * FROM claude_calls").query().singleRow();
        assertEquals("SETTLED", row.get("status"));
        assertEquals("REVIEW", row.get("purpose"));
        assertEquals("claude-opus-5-5", row.get("model"));
        assertEquals(1500L, row.get("input_tokens"));
        assertEquals(900L, row.get("output_tokens"));
        assertEquals(1000L, row.get("cache_write_tokens"));
        assertEquals(2000L, row.get("cache_read_tokens"));
        // 1500 x 4 + 900 x 20 + 1000 x 5 + 2000 x 0.20 = 29,400 per million.
        assertEquals(new BigDecimal("0.029400"), row.get("actual_usd"));
        // 1,000 + 10 bytes at the dearest input rate 5, and 4,000 output tokens at 20.
        assertEquals(new BigDecimal("0.085050"), row.get("reserved_usd"));
    }

    @ParameterizedTest
    @CsvSource({"400, RELEASED", "401, RELEASED", "429, RELEASED", "529, RELEASED", "408, UNKNOWN", "500, UNKNOWN",
            "504, UNKNOWN"})
    void anErrorStatusIsReleasedOnlyWhenTheModelDidNotRun(int status, String expected) {
        API.fails(status).fails(status);
        assertThrows(RuntimeException.class, () -> claude.complete(request()));
        assertEquals(2, API.requests(), "the resilience4j retry only, none by the SDK");
        assertEquals(List.of(expected, expected), statuses());
    }

    @Test
    void aBrokenConnectionKeepsItsReservationAndTheRetryIsASecondCall() {
        API.dropsTheConnection().answers("second", "end_turn", 100, 100);
        assertEquals("second", claude.complete(request()));
        assertEquals(2, API.requests());
        assertEquals(List.of("UNKNOWN", "SETTLED"), statuses());
    }

    @Test
    void aCutOffAnswerIsAClearFailurePaidOnceAndNotRetried() {
        API.answers("{\"action\":\"BU", "max_tokens", 100, 4000);
        liveHandler.handle(trigger("AAPL"));

        assertEquals(1, API.requests());
        assertEquals(List.of("SETTLED"), statuses());
        verify(notifier).alert(eq("AAPL"), contains("answer cut off at max_tokens (4000)"));
    }

    @Test
    void aRefusalIsAClearFailurePaidOnceAndNotRetried() {
        API.answers("", "refusal", 100, 0);
        ClaudeAnswerException e = assertThrows(ClaudeAnswerException.class, () -> claude.complete(request()));
        assertTrue(e.getMessage().startsWith("Claude declined"), e.getMessage());
        assertEquals(1, API.requests());
        assertEquals(List.of("SETTLED"), statuses());
        assertEquals(0, breaker().getMetrics().getNumberOfFailedCalls());
    }

    @Test
    void aSpentBudgetMakesNoCallOneAlertAndNoNoVerdictMessages() {
        spendTheWholeDay();
        for (String symbol : List.of("AAPL", "MSFT", "NVDA", "AAPL")) {
            liveHandler.handle(trigger(symbol));
        }
        assertThrows(ClaudeBudgetExceededException.class, () -> reviewer.review("summary"));

        assertEquals(0, API.requests());
        assertEquals(List.of("SETTLED"), statuses());
        verify(notifier, times(1)).deliver(any(), any());
        verify(notifier, never()).alert(any(), any());
        verify(notifier, never()).send(any(), any());
        assertEquals(0, breaker().getMetrics().getNumberOfBufferedCalls(), "refusals are not failures of the API");
    }

    @Test
    void aHeldSymbolStillGetsAVerdictFromTheReserve() {
        buy("NVDA");
        db.sql("""
                        INSERT INTO claude_calls (bucket, budget_key, purpose, model, status, actual_usd, created_at)
                        VALUES ('SIGNALS', to_char(now() AT TIME ZONE 'America/New_York', 'YYYY-MM-DD'), 'VERDICT',
                                'claude-opus-5-5', 'SETTLED', 0.69, now())
                        """).update();
        API.answers(HOLD, "end_turn", 100, 100);

        liveHandler.handle(trigger("AAPL"));
        assertEquals(0, API.requests(), "AAPL is not held: the open part is used up");
        liveHandler.handle(trigger("NVDA"));
        assertEquals(1, API.requests());
        verify(notifier).send(any(), eq("HOLD"));
    }

    @Test
    void aFiredStopStillBecomesAPendingSellAndAPromptWhenTheBudgetIsSpent() {
        buy("MSFT");
        spendTheWholeDay();
        liveHandler.handle(trigger("MSFT"));

        exitHandler.handle(new ExitSignal("MSFT", ExitType.EXIT_STOP, new BigDecimal("95"), new BigDecimal("96")));

        List<ExecutionRow> pending = executions.findPending();
        assertEquals(1, pending.size());
        assertEquals("MSFT", pending.get(0).symbol());
        assertEquals(Action.SELL, pending.get(0).action());
        assertEquals(ExecutionSource.EXIT, pending.get(0).source());
        verify(gateway).promptExecution(anyLong(), eq("MSFT"), eq(Action.SELL), any(), any());
        verify(notifier).send(any(), contains("SELL MSFT now"));
        assertEquals(0, API.requests());
        assertEquals(List.of("SETTLED"), statuses());
    }

    private void buy(String symbol) {
        wallet.applyAt(new Verdict(symbol, Action.BUY, BigDecimal.ONE, new BigDecimal("100"), null, null, 1.0,
                "test", Instant.now().plusSeconds(900)), new BigDecimal("100"), null);
    }
}
