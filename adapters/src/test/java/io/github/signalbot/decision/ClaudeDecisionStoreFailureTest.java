package io.github.signalbot.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionFailedException;
import io.github.signalbot.persistence.DecisionStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A failing {@link DecisionStore} never hides a verdict or a decision failure (SB-228). Fake client only. */
class ClaudeDecisionStoreFailureTest {

    private final ClaudeClient claude = mock(ClaudeClient.class);
    private final DecisionStore store = mock(DecisionStore.class);
    private final ClaudePromptBuilder prompts = new ClaudePromptBuilder();
    private final ObjectMapper json = new ObjectMapper();
    private final ClaudeDecisionEngine engine = new ClaudeDecisionEngine(
            claude, prompts, new ClaudeVerdictParser(), store, json);
    private final DecisionContext ctx =
            new DecisionContext("AAPL", "news", null, List.of(), List.of(), null, null, true);

    private void storeThrows() {
        doThrow(new RuntimeException("db down")).when(store)
                .record(any(), any(), any(), any(), any(), any(), any());
    }

    private String storedRequest(String action) {
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        verify(store).record(eq("AAPL"), eq("news"), request.capture(), anyString(), eq(action), any(), any());
        return request.getValue();
    }

    @Test
    void goodResponseStillReturnsItsVerdictWhenTheStoreFails() throws Exception {
        storeThrows();
        when(claude.complete(any(), any()))
                .thenReturn("{\"action\":\"HOLD\",\"quantity\":0,\"confidence\":0.3,\"whatChanged\":\"nothing\"}");

        Verdict verdict = engine.decide(ctx);

        assertEquals(Action.HOLD, verdict.action());
        assertEquals("AAPL", verdict.symbol());
        assertEquals(prompts.userPrompt(ctx), json.readTree(storedRequest("HOLD")).get("user").asText());
    }

    @Test
    void callFailureStillThrowsWhenTheStoreFails() throws Exception {
        storeThrows();
        when(claude.complete(any(), any())).thenThrow(new RuntimeException("503 overloaded"));

        var e = assertThrows(DecisionFailedException.class, () -> engine.decide(ctx));

        assertEquals("Claude call failed: 503 overloaded", e.getMessage());
        assertEquals(prompts.userPrompt(ctx), json.readTree(storedRequest("ERROR")).get("user").asText());
        verify(store).record(any(), any(), any(), any(), eq("ERROR"), isNull(), eq(e.getMessage()));
    }

    @Test
    void unusableResponseStillThrowsWhenTheStoreFails() throws Exception {
        storeThrows();
        when(claude.complete(any(), any())).thenReturn("Sorry, I can't help with that.");

        var e = assertThrows(DecisionFailedException.class, () -> engine.decide(ctx));

        assertEquals(prompts.userPrompt(ctx), json.readTree(storedRequest("ERROR")).get("user").asText());
        verify(store).record(any(), any(), any(), any(), eq("ERROR"), isNull(), eq(e.getMessage()));
    }
}
