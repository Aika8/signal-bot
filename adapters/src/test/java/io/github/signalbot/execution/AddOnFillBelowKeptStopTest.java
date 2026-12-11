package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An add-on BUY of a held symbol arms the held position's higher stop (StopNeverLowered); a fill at or below that
 * kept stop is refused like a fill at or below the execution's own stop (D-002), so the exit guard never sells at
 * once for a fee-only loss.
 */
class AddOnFillBelowKeptStopTest {

    private static final long ID = 1L;
    private static final String SYMBOL = "AAPL";
    private static final BigDecimal KEPT_STOP = new BigDecimal("95");
    private static final BigDecimal NEW_STOP = new BigDecimal("90");

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ExitGuard exitGuard = new ExitGuard();

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore,
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction());
    }

    private void pendingAddOnBuy() {
        when(guardStore.findAllGuards()).thenReturn(List.of(
                new StoredGuard(SYMBOL, KEPT_STOP, null, null, null, false, new BigDecimal("5000"))));
        when(store.find(ID)).thenReturn(Optional.of(new ExecutionRow(ID, SYMBOL, Action.BUY, ExecutionSource.VERDICT,
                new BigDecimal("2"), NEW_STOP, new BigDecimal("120"), new BigDecimal("100"),
                ExecutionState.PENDING, Instant.now().minusSeconds(10))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"94", "95", "95.00"})
    void addOnFilledAtOrBelowTheKeptStopIsRefused(String price) {
        pendingAddOnBuy();
        when(store.markFailed(eq(ID), any(), any())).thenReturn(true);

        ExecutionResult result = service().fill(ID, new BigDecimal(price));

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        assertTrue(result.message().contains("at or below the stop"), result.message());
        verify(store).markFailed(eq(ID), argThat(r -> r.contains("at or below the stop") && r.contains(price)
                && r.contains("95")), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(guardStore, never()).upsert(any(), any(), any());
        verify(guardStore, never()).saveTrailing(any(), any(), any());
        assertTrue(exitGuard.armedSymbols().isEmpty());
    }

    @Test
    void addOnFilledJustAboveTheKeptStopIsFilled() {
        pendingAddOnBuy();
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("500"), BigDecimal.ZERO,
                new BigDecimal("501"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), eq(ID))).thenReturn(new PaperFill(SYMBOL, Action.BUY,
                new BigDecimal("2"), new BigDecimal("95.01"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));

        ExecutionResult result = service().fill(ID, new BigDecimal("95.01"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("95.01")), eq(ID));
        verify(guardStore).upsert(eq(SYMBOL), eq(KEPT_STOP), eq(new BigDecimal("120")));
        verify(store, never()).markFailed(anyLong(), any(), any());
        assertTrue(exitGuard.armedSymbols().contains(SYMBOL));
    }
}
