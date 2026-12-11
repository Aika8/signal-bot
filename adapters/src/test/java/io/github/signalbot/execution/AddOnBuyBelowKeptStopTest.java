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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * An add-on BUY filled at or below the held position's kept stop is refused (D-002): the whole position would get a
 * stop above its entry. A fill above the kept stop and a first BUY are filled as before.
 */
class AddOnBuyBelowKeptStopTest {

    private static final long ID = 1L;
    private static final String SYMBOL = "AAPL";
    private static final BigDecimal KEPT = new BigDecimal("95");
    private static final BigDecimal OWN_STOP = new BigDecimal("88");
    private static final BigDecimal TAKE_PROFIT = new BigDecimal("120");

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExitGuard exitGuard = new ExitGuard();

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore,
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction());
    }

    private void pendingAddOnBuy() {
        when(store.find(ID)).thenReturn(Optional.of(new ExecutionRow(ID, SYMBOL, Action.BUY, ExecutionSource.VERDICT,
                new BigDecimal("2"), OWN_STOP, TAKE_PROFIT, new BigDecimal("96"), ExecutionState.PENDING,
                Instant.now().minusSeconds(10))));
    }

    private static List<StoredGuard> heldAtKeptStop() {
        return List.of(new StoredGuard(SYMBOL, KEPT, null, null, null, false, new BigDecimal("5000")));
    }

    private void walletBooks(String price) {
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("190"), BigDecimal.ZERO,
                new BigDecimal("191"), "us-per-share");
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), eq(ID))).thenReturn(new PaperFill(SYMBOL, Action.BUY,
                new BigDecimal("2"), new BigDecimal(price), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private void assertRefused(ExecutionResult result, String price) {
        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        assertTrue(result.message().contains("kept stop"), result.message());
        verify(store).markFailed(eq(ID), argThat(r -> r.contains("kept stop") && r.contains(price)
                && r.contains("95")), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(guardStore, never()).upsert(any(), any(), any());
        verify(guardStore, never()).saveTrailing(any(), any(), any());
        assertTrue(exitGuard.armedSymbols().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"94", "95", "95.00"})
    void addOnBuyFilledAtOrBelowTheKeptStopIsRefused(String price) {
        when(guardStore.findAllGuards()).thenReturn(heldAtKeptStop());
        pendingAddOnBuy();
        when(store.markFailed(eq(ID), any(), any())).thenReturn(true);

        assertRefused(service().fill(ID, new BigDecimal(price)), price);
    }

    @ParameterizedTest
    @ValueSource(strings = {"94", "95"})
    void addOnBuyFilledAtTheLastPriceAtOrBelowTheKeptStopIsRefused(String price) {
        when(guardStore.findAllGuards()).thenReturn(heldAtKeptStop());
        pendingAddOnBuy();
        when(assembler.snapshot(SYMBOL)).thenReturn(
                new PriceSnapshot(SYMBOL, new BigDecimal(price), new BigDecimal("96"), Instant.now()));
        when(store.markFailed(eq(ID), any(), any())).thenReturn(true);

        assertRefused(service().fillAtLastPrice(ID), price);
    }

    @Test
    void refusalThatLosesTheRaceReportsTheCurrentState() {
        when(guardStore.findAllGuards()).thenReturn(heldAtKeptStop());
        pendingAddOnBuy();
        when(store.markFailed(eq(ID), any(), any())).thenReturn(false);

        ExecutionResult result = service().fill(ID, new BigDecimal("94"));

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void addOnBuyFilledJustAboveTheKeptStopIsBookedWithTheKeptStop() {
        when(guardStore.findAllGuards()).thenReturn(heldAtKeptStop());
        pendingAddOnBuy();
        walletBooks("95.01");

        ExecutionResult result = service().fill(ID, new BigDecimal("95.01"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("95.01")), eq(ID));
        verify(guardStore).upsert(SYMBOL, KEPT, TAKE_PROFIT);
        verify(store, never()).markFailed(anyLong(), any(), any());
        assertTrue(exitGuard.onPrice(SYMBOL, new BigDecimal("94.99")).isPresent(), "armed at the kept stop 95");
    }

    @Test
    void firstBuyWithoutAStoredGuardIsFilledAsToday() {
        when(guardStore.findAllGuards()).thenReturn(List.of());
        pendingAddOnBuy();
        walletBooks("94");

        ExecutionResult result = service().fill(ID, new BigDecimal("94"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(guardStore).upsert(SYMBOL, OWN_STOP, TAKE_PROFIT);
        verify(store, never()).markFailed(anyLong(), any(), any());
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("90")).isPresent());
    }

    @Test
    void aFailingGuardReadBeforeTheFillKeepsTodaysBehaviour() {
        when(guardStore.findAllGuards()).thenThrow(new IllegalStateException("db down")).thenReturn(List.of());
        pendingAddOnBuy();
        walletBooks("94");

        ExecutionResult result = service().fill(ID, new BigDecimal("94"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("94")), eq(ID));
    }
}
