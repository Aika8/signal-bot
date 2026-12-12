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
import org.junit.jupiter.api.Test;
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
 * A BUY that was PENDING before a protective exit of the same symbol fired is refused while the EXIT SELL waits: the
 * fired exit deleted the stored guard, so the fill would arm the BUY's own, lower stop for the whole position
 * (D-002). Without a PENDING exit, or with one of another symbol, the BUY is filled as before.
 */
class PendingBuyAfterExitTest {

    private static final long BUY_ID = 1L;
    private static final long EXIT_ID = 2L;
    private static final String SYMBOL = "AAPL";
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

    private static ExecutionRow buy() {
        return new ExecutionRow(BUY_ID, SYMBOL, Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"), OWN_STOP,
                TAKE_PROFIT, new BigDecimal("96"), ExecutionState.PENDING, Instant.now().minusSeconds(120));
    }

    private static ExecutionRow sell(String symbol, ExecutionSource source) {
        return new ExecutionRow(EXIT_ID, symbol, Action.SELL, source, new BigDecimal("10"), null, null,
                new BigDecimal("94"), ExecutionState.PENDING, Instant.now().minusSeconds(10));
    }

    /** The BUY was submitted first, then the stop fired: the guard is gone and the EXIT SELL waits after the BUY. */
    private void buyPendingThenExitFired(ExecutionRow secondRow) {
        when(store.find(BUY_ID)).thenReturn(Optional.of(buy()));
        when(store.findPending()).thenReturn(List.of(buy(), secondRow));
        when(guardStore.findAllGuards()).thenReturn(List.of());
    }

    private void walletBooks(String price) {
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("190"), BigDecimal.ZERO,
                new BigDecimal("191"), "us-per-share");
        when(store.markFilled(eq(BUY_ID), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), eq(BUY_ID))).thenReturn(new PaperFill(SYMBOL, Action.BUY,
                new BigDecimal("2"), new BigDecimal(price), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private void assertRefused(ExecutionResult result) {
        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        assertTrue(result.message().contains("protective exit") && result.message().contains("PENDING"),
                result.message());
        verify(store).markFailed(eq(BUY_ID), argThat(r -> r.contains("execution " + EXIT_ID)), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(guardStore, never()).upsert(any(), any(), any());
        verify(guardStore, never()).saveTrailing(any(), any(), any());
        assertTrue(exitGuard.armedSymbols().isEmpty(), "no lower stop armed");
    }

    @Test
    void confirmingTheBuyWhileTheExitIsPendingIsRefused() {
        buyPendingThenExitFired(sell(SYMBOL, ExecutionSource.EXIT));
        when(store.markFailed(eq(BUY_ID), any(), any())).thenReturn(true);

        assertRefused(service().fill(BUY_ID, new BigDecimal("96")));
    }

    @Test
    void autoFillAtTheLastPriceWhileTheExitIsPendingIsRefused() {
        buyPendingThenExitFired(sell(SYMBOL, ExecutionSource.EXIT));
        when(assembler.snapshot(SYMBOL)).thenReturn(
                new PriceSnapshot(SYMBOL, new BigDecimal("96"), new BigDecimal("96.1"), Instant.now()));
        when(store.markFailed(eq(BUY_ID), any(), any())).thenReturn(true);

        assertRefused(service().fillAtLastPrice(BUY_ID));
    }

    @Test
    void refusalThatLosesTheRaceReportsTheCurrentState() {
        buyPendingThenExitFired(sell(SYMBOL, ExecutionSource.EXIT));
        when(store.markFailed(eq(BUY_ID), any(), any())).thenReturn(false);

        ExecutionResult result = service().fill(BUY_ID, new BigDecimal("96"));

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(guardStore, never()).upsert(any(), any(), any());
    }

    @Test
    void aPendingExitOfAnotherSymbolDoesNotBlockTheBuy() {
        buyPendingThenExitFired(sell("MSFT", ExecutionSource.EXIT));
        walletBooks("96");

        ExecutionResult result = service().fill(BUY_ID, new BigDecimal("96"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(guardStore).upsert(SYMBOL, OWN_STOP, TAKE_PROFIT);
    }

    @Test
    void aPendingVerdictSellOfTheSymbolDoesNotBlockTheBuy() {
        buyPendingThenExitFired(sell(SYMBOL, ExecutionSource.VERDICT));
        walletBooks("96");

        ExecutionResult result = service().fill(BUY_ID, new BigDecimal("96"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(store, never()).markFailed(anyLong(), any(), any());
    }

    @Test
    void aFailingPendingReadBeforeTheFillKeepsTodaysBehaviour() {
        when(store.find(BUY_ID)).thenReturn(Optional.of(buy()));
        when(store.findPending()).thenThrow(new IllegalStateException("db down"));
        when(guardStore.findAllGuards()).thenReturn(List.of());
        walletBooks("96");

        ExecutionResult result = service().fill(BUY_ID, new BigDecimal("96"));

        assertEquals(Outcome.FILLED, result.outcome());
    }
}
