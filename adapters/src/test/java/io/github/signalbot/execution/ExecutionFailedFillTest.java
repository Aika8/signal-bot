package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.application.trigger.TriggerSignal;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A BUY fill the paper wallet rejects leaves no trace: the row is FAILED with the wallet's message, no exit guard is
 * armed and the trigger reference price stays where it was.
 */
class ExecutionFailedFillTest {

    private static final String WALLET_MESSAGE = "Insufficient KZT cash for AAPL";

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ExitGuard exitGuard = new ExitGuard();
    private final TriggerEvaluator triggerEvaluator =
            new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(ExecutionGateway.class));
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore, triggerEvaluator,
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction());
    }

    private static ExecutionRow buy7(ExecutionState state) {
        return new ExecutionRow(7L, "AAPL", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), state,
                Instant.now().minusSeconds(10));
    }

    @Test
    void walletFailureMarksFailedOnceAndLeavesNoGuardAndNoNewReference() {
        Instant before = Instant.now();
        triggerEvaluator.setReferencePrice("AAPL", new BigDecimal("100"), before);
        when(store.find(7L)).thenReturn(Optional.of(buy7(ExecutionState.PENDING)));
        when(store.markFilled(eq(7L), any(), any(), any(), anyLong())).thenReturn(true);
        when(store.markFailed(eq(7L), any(), any())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), any())).thenThrow(new IllegalStateException(WALLET_MESSAGE));

        ExecutionResult result = service().fill(7L, new BigDecimal("151"));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        assertEquals(WALLET_MESSAGE, result.detail());
        assertNull(result.fillPrice());
        assertTrue(result.message().contains(WALLET_MESSAGE), result.message());
        verify(store, times(1)).markFailed(eq(7L), eq(WALLET_MESSAGE), any());

        assertTrue(exitGuard.armedSymbols().isEmpty(), "armed: " + exitGuard.armedSymbols());
        verify(guardStore, never()).upsert(any(), any(), any());
        verify(guardStore, never()).saveTrailing(any(), any(), any());

        // Reference still 100: a tick at the would-be fill price is a 51 % move and fires. Had the failed fill set
        // the reference to 151, the same tick would be no move at all.
        Optional<TriggerSignal> atFillPrice =
                triggerEvaluator.onPriceTick("AAPL", new BigDecimal("151"), before.plusSeconds(30));
        assertTrue(atFillPrice.isPresent(), "the reference moved to the failed fill price");
    }

    @Test
    void walletFailureAfterSomeoneElseResolvedItIsNotPending() {
        // fill() reads PENDING, failed() still reads PENDING, then markFailed loses the race and the row is FILLED.
        when(store.find(7L)).thenReturn(Optional.of(buy7(ExecutionState.PENDING)),
                Optional.of(buy7(ExecutionState.PENDING)), Optional.of(buy7(ExecutionState.FILLED)));
        when(store.markFilled(eq(7L), any(), any(), any(), anyLong())).thenReturn(true);
        when(store.markFailed(eq(7L), any(), any())).thenReturn(false);
        when(paperWallet.applyAt(any(), any(), any())).thenThrow(new IllegalStateException(WALLET_MESSAGE));

        ExecutionResult result = service().fill(7L, new BigDecimal("151"));

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        assertEquals(ExecutionState.FILLED, result.state());
        assertNull(result.detail());
        verify(store, times(1)).markFailed(eq(7L), eq(WALLET_MESSAGE), any());
        assertTrue(exitGuard.armedSymbols().isEmpty(), "armed: " + exitGuard.armedSymbols());
    }
}
