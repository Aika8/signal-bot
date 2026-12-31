package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.Debouncer;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.decision.ClaudeBudget;
import io.github.signalbot.decision.ClaudePromptBuilder;
import io.github.signalbot.decision.ClaudeRequest;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-014: a dry-run trigger is counted with its estimated cost, after the debounce, and calls nobody. */
class DryRunRecorderTest {

    private static final Instant T0 = Instant.parse("2026-12-30T15:00:00Z");

    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ClaudeBudget budget = mock(ClaudeBudget.class);
    private final LiveDecisionHandler live = mock(LiveDecisionHandler.class);
    private final SignalDispatcher dispatcher = new SignalDispatcher(new Debouncer(Duration.ofMinutes(10)),
            new TriggerProperties(true, new BigDecimal("0.03"), 15, 10, 2, "0 */5 * * * *", "0 0 6 * * *"), live,
            new DryRunRecorder(assembler, new ClaudePromptBuilder(), budget));

    private static TriggerSignal signal(Instant at) {
        return new TriggerSignal("AAPL", TriggerType.NEWS, "a headline", at);
    }

    private static DecisionContext context() {
        return new DecisionContext("AAPL", "a headline", null, List.of(), List.of(), null, null, true);
    }

    @Test
    void theRealPromptIsRecordedOncePerDebouncedTrigger() {
        when(assembler.assemble(any(), any(), any())).thenReturn(context());
        dispatcher.dispatch(signal(T0));
        dispatcher.dispatch(signal(T0.plusSeconds(60)));

        ArgumentCaptor<ClaudeRequest> prompt = ArgumentCaptor.forClass(ClaudeRequest.class);
        verify(budget).recordDryRun(eq("AAPL"), prompt.capture());
        assertEquals(new ClaudePromptBuilder().systemPrompt(), prompt.getValue().system());
        assertTrue(prompt.getValue().user().contains("a headline"));
        verify(live, never()).handle(any());
    }

    @Test
    void aFailedContextIsStillCounted() {
        when(assembler.assemble(any(), any(), any())).thenThrow(new SourceFailureException("news", "503"));
        dispatcher.dispatch(signal(T0));
        verify(budget).recordDryRun(eq("AAPL"), isNull());
    }

    @Test
    void aFailedDatabaseDoesNotReachTheFeed() {
        when(assembler.assemble(any(), any(), any())).thenReturn(context());
        doThrow(new IllegalStateException("down")).when(budget).recordDryRun(any(), any());
        dispatcher.dispatch(signal(T0));
    }
}
