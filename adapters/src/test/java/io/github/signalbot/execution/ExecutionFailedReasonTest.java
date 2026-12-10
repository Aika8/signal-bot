package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The FAILED reason never reads "null" when the paper wallet throws an exception without a message. */
class ExecutionFailedReasonTest {

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(ExecutionGateway.class));
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, new ExitGuard(),
                mock(PositionGuardStore.class),
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction());
    }

    private void pendingExecution5() {
        ExecutionRow row = new ExecutionRow(5L, "AAPL", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), ExecutionState.PENDING,
                Instant.now().minusSeconds(10));
        when(store.find(5L)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(5L), any(), any(), any(), anyLong())).thenReturn(true);
        when(store.markFailed(eq(5L), any(), any())).thenReturn(true);
    }

    @Test
    void exceptionWithoutMessageIsNamedByItsType() {
        pendingExecution5();
        when(paperWallet.applyAt(any(), any(), any())).thenThrow(new NullPointerException());

        ExecutionResult result = service().fill(5L, new BigDecimal("151"));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals("Fill failed: NullPointerException. Execution 5 marked FAILED; paper wallet unchanged.",
                result.message());
        verify(store).markFailed(eq(5L), eq("NullPointerException"), any());
    }

    @Test
    void exceptionWithBlankMessageIsNamedByItsType() {
        pendingExecution5();
        when(paperWallet.applyAt(any(), any(), any())).thenThrow(new IllegalStateException("  "));

        ExecutionResult result = service().fill(5L, new BigDecimal("151"));

        assertEquals(Outcome.FAILED, result.outcome());
        verify(store).markFailed(eq(5L), eq("IllegalStateException"), any());
    }

    @Test
    void exceptionWithMessageKeepsTheMessage() {
        pendingExecution5();
        when(paperWallet.applyAt(any(), any(), any()))
                .thenThrow(new IllegalStateException("No position to sell for AAPL"));

        ExecutionResult result = service().fill(5L, new BigDecimal("151"));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals("Fill failed: No position to sell for AAPL. Execution 5 marked FAILED; paper wallet unchanged.",
                result.message());
        verify(store).markFailed(eq(5L), eq("No position to sell for AAPL"), any());
    }
}
