package io.github.signalbot.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.port.DecisionFailedException;
import io.github.signalbot.persistence.DecisionStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A message-less Claude failure never reads as "Claude call failed: null" (AUTO-20261209-28). */
class ClaudeDecisionEngineNullCauseTest {

    private final ClaudeClient claude = mock(ClaudeClient.class);
    private final DecisionStore store = mock(DecisionStore.class);
    private final ClaudeDecisionEngine engine = new ClaudeDecisionEngine(
            claude, new ClaudePromptBuilder(), new ClaudeVerdictParser(), store, new ObjectMapper());
    private final DecisionContext ctx =
            new DecisionContext("AAPL", "news", null, List.of(), List.of(), null, null, true);

    @Test
    void messageLessCauseIsNamedByItsClass() {
        when(claude.complete(any(), any())).thenThrow(new RuntimeException());
        var e = assertThrows(DecisionFailedException.class, () -> engine.decide(ctx));
        assertEquals("Claude call failed: RuntimeException", e.getMessage());
        verify(store).record(eq("AAPL"), eq("news"), any(), any(), eq("ERROR"), isNull(),
                eq("Claude call failed: RuntimeException"));
    }

    @Test
    void blankMessageIsNamedByItsClass() {
        when(claude.complete(any(), any())).thenThrow(new IllegalStateException("  "));
        var e = assertThrows(DecisionFailedException.class, () -> engine.decide(ctx));
        assertEquals("Claude call failed: IllegalStateException", e.getMessage());
    }

    @Test
    void causeWithMessageKeepsTodaysText() {
        when(claude.complete(any(), any())).thenThrow(new RuntimeException("503 overloaded"));
        var e = assertThrows(DecisionFailedException.class, () -> engine.decide(ctx));
        assertEquals("Claude call failed: 503 overloaded", e.getMessage());
        verify(store).record(eq("AAPL"), eq("news"), any(), any(), eq("ERROR"), isNull(),
                eq("Claude call failed: 503 overloaded"));
    }
}
