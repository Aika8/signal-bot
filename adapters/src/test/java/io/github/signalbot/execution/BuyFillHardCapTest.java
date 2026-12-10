package io.github.signalbot.execution;

import io.github.signalbot.application.risk.StopSource;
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
import org.mockito.ArgumentCaptor;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261206-9: a BUY sized for 1R (D-003) and filled so far above its stop that the same quantity risks more than
 * the 2 % hard cap books nothing and is marked FAILED; at the cap, without sizing facts, and for a SELL it fills.
 */
class BuyFillHardCapTest {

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

    /** Entry 100, stop 96: riskPerShare 4 = 1R; the 2 % cap allows 8 per share, a fill up to 104. */
    private static final SizingInfo SIZING = new SizingInfo(StopSource.ATR, new BigDecimal("96"),
            new BigDecimal("2"), new BigDecimal("4"), new BigDecimal("52500"), new BigDecimal("10"));

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore,
                triggerEvaluator, assembler, TransactionOperations.withoutTransaction());
    }

    private static ExecutionRow row(Action action, SizingInfo sizing) {
        return new ExecutionRow(1L, "AAPL", action, ExecutionSource.VERDICT, new BigDecimal("10"),
                new BigDecimal("96"), new BigDecimal("120"), new BigDecimal("100"), ExecutionState.PENDING,
                Instant.now().minusSeconds(10), sizing);
    }

    private void givenPending(ExecutionRow row) {
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        when(store.markFailed(eq(1L), anyString(), any())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), any())).thenAnswer(inv -> new PaperFill("AAPL", row.action(),
                new BigDecimal("10"), inv.getArgument(1), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private void assertRefused(ExecutionResult result) {
        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(store).markFailed(eq(1L), reason.capture(), any());
        assertTrue(reason.getValue().contains("hard cap"), reason.getValue());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(guardStore, never()).upsert(any(), any(), any());
        verify(guardStore, never()).saveTrailing(any(), any(), any());
        assertTrue(exitGuard.armedSymbols().isEmpty());
    }

    @Test
    void buyFilledExactlyAtTheCapIsFilled() {
        givenPending(row(Action.BUY, SIZING));

        ExecutionResult result = service().fill(1L, new BigDecimal("104"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("104")), eq(1L));
        verify(guardStore).upsert(eq("AAPL"), eq(new BigDecimal("96")), eq(new BigDecimal("120")));
        verify(store, never()).markFailed(anyLong(), any(), any());
        assertTrue(exitGuard.armedSymbols().contains("AAPL"));
    }

    @Test
    void buyFilledAboveTheCapBooksNothing() {
        givenPending(row(Action.BUY, SIZING));

        ExecutionResult result = service().fill(1L, new BigDecimal("104.01"));

        assertRefused(result);
        assertTrue(result.message().contains("hard cap"), result.message());
    }

    @Test
    void buyFilledAtLastPriceAboveTheCapBooksNothing() {
        givenPending(row(Action.BUY, SIZING));
        when(assembler.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", new BigDecimal("104.01"), new BigDecimal("100"), Instant.now()));

        assertRefused(service().fillAtLastPrice(1L));
    }

    @Test
    void refusedFillThatLostTheRaceIsReportedUnchanged() {
        ExecutionRow pendingRow = row(Action.BUY, SIZING);
        when(store.find(1L)).thenReturn(Optional.of(pendingRow), Optional.of(new ExecutionRow(1L, "AAPL", Action.BUY,
                ExecutionSource.VERDICT, new BigDecimal("10"), new BigDecimal("96"), new BigDecimal("120"),
                new BigDecimal("100"), ExecutionState.FILLED, pendingRow.pushedAt(), SIZING)));
        when(store.markFailed(eq(1L), anyString(), any())).thenReturn(false);

        ExecutionResult result = service().fill(1L, new BigDecimal("104.01"));

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void buyWithoutSizingIsFilledAsToday() {
        givenPending(row(Action.BUY, null));

        assertEquals(Outcome.FILLED, service().fill(1L, new BigDecimal("500")).outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("500")), eq(1L));
        verify(store, never()).markFailed(anyLong(), any(), any());
    }

    @Test
    void buyWithoutRiskPerShareIsFilledAsToday() {
        SizingInfo noRisk = new SizingInfo(StopSource.ATR, new BigDecimal("96"), new BigDecimal("2"), null,
                new BigDecimal("52500"), new BigDecimal("10"));
        givenPending(row(Action.BUY, noRisk));

        assertEquals(Outcome.FILLED, service().fill(1L, new BigDecimal("500")).outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("500")), eq(1L));
        verify(store, never()).markFailed(anyLong(), any(), any());
    }

    @Test
    void sellIsFilledAsToday() {
        givenPending(row(Action.SELL, SIZING));

        assertEquals(Outcome.FILLED, service().fill(1L, new BigDecimal("500")).outcome());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("500")), eq(1L));
        verify(store, never()).markFailed(anyLong(), any(), any());
    }
}
