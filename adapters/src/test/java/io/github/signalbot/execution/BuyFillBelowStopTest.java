package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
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
 * A BUY whose fill price is at or below its own stop is refused (D-002: a stop above the entry is no stop): nothing
 * is booked, no guard is stored or armed, the row is FAILED. A fill above the stop and SELLs are unchanged.
 */
class BuyFillBelowStopTest {

    private static final long ID = 1L;
    private static final String SYMBOL = "AAPL";
    private static final BigDecimal STOP = new BigDecimal("90");

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);
    private final ExitGuard exitGuard = new ExitGuard();
    private final TriggerEvaluator triggerEvaluator =
            new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));
    private final FeeBreakdown fee = new FeeBreakdown(new BigDecimal("5.25"), new BigDecimal("525"),
            BigDecimal.ZERO, new BigDecimal("530.25"), "us-per-share");

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore,
                triggerEvaluator, assembler, TransactionOperations.withoutTransaction());
    }

    private static ExecutionRow pendingRow(Action action) {
        return new ExecutionRow(ID, SYMBOL, action, ExecutionSource.VERDICT, new BigDecimal("2"),
                STOP, new BigDecimal("120"), new BigDecimal("100"), ExecutionState.PENDING,
                Instant.now().minusSeconds(10));
    }

    private void walletBooks(Action action, String price) {
        when(paperWallet.applyAt(any(), any(), eq(ID))).thenReturn(new PaperFill(SYMBOL, action,
                new BigDecimal("2"), new BigDecimal(price), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private void assertRefused(ExecutionResult result, String price) {
        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        assertTrue(result.message().contains("at or below the stop"), result.message());
        verify(store).markFailed(eq(ID), argThat(r -> r.contains("at or below the stop")
                && r.contains(price) && r.contains("90")), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(guardStore, never()).upsert(any(), any(), any());
        verify(guardStore, never()).saveTrailing(any(), any(), any());
        assertTrue(exitGuard.armedSymbols().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"89.5", "90", "90.00"})
    void buyFilledAtOrBelowTheStopIsRefused(String price) {
        when(store.find(ID)).thenReturn(Optional.of(pendingRow(Action.BUY)));
        when(store.markFailed(eq(ID), any(), any())).thenReturn(true);

        ExecutionResult result = service().fill(ID, new BigDecimal(price));

        assertRefused(result, price);
    }

    @ParameterizedTest
    @ValueSource(strings = {"89.5", "90"})
    void buyFilledAtTheLastPriceAtOrBelowTheStopIsRefused(String price) {
        when(store.find(ID)).thenReturn(Optional.of(pendingRow(Action.BUY)));
        when(assembler.snapshot(SYMBOL)).thenReturn(
                new PriceSnapshot(SYMBOL, new BigDecimal(price), new BigDecimal("100"), Instant.now()));
        when(store.markFailed(eq(ID), any(), any())).thenReturn(true);

        ExecutionResult result = service().fillAtLastPrice(ID);

        assertRefused(result, price);
    }

    @Test
    void refusalThatLosesTheRaceReportsTheCurrentState() {
        when(store.find(ID)).thenReturn(Optional.of(pendingRow(Action.BUY)), Optional.of(new ExecutionRow(ID, SYMBOL,
                Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"), STOP, new BigDecimal("120"),
                new BigDecimal("100"), ExecutionState.SKIPPED, Instant.now().minusSeconds(10))));
        when(store.markFailed(eq(ID), any(), any())).thenReturn(false);

        ExecutionResult result = service().fill(ID, new BigDecimal("89.5"));

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        assertEquals(ExecutionState.SKIPPED, result.state());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void buyFilledJustAboveTheStopIsFilled() {
        when(store.find(ID)).thenReturn(Optional.of(pendingRow(Action.BUY)));
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        walletBooks(Action.BUY, "90.01");

        ExecutionResult result = service().fill(ID, new BigDecimal("90.01"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("90.01")), eq(ID));
        verify(guardStore).upsert(eq(SYMBOL), eq(STOP), eq(new BigDecimal("120")));
        verify(store, never()).markFailed(anyLong(), any(), any());
        assertTrue(exitGuard.armedSymbols().contains(SYMBOL));
    }

    @Test
    void sellFilledBelowTheStopIsFilledAsToday() {
        when(store.find(ID)).thenReturn(Optional.of(pendingRow(Action.SELL)));
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        walletBooks(Action.SELL, "89.5");

        ExecutionResult result = service().fill(ID, new BigDecimal("89.5"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("89.5")), eq(ID));
        verify(store, never()).markFailed(anyLong(), any(), any());
        verify(guardStore).delete(SYMBOL);
    }
}
