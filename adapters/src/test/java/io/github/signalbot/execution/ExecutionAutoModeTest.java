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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SB-211: {@link ExecutionService#sweep()} in AUTO mode at the {@code autoFillDelay} edge, a row without a last price
 * retried on the next sweep, and MANUAL mode never filling. {@code sweep()} reads {@code Instant.now()} itself (no
 * {@code Clock}), so {@code pushedAt} is set relative to now with a margin of seconds on the side the test needs.
 * The timeout edge itself is SB-107's and is not repeated here.
 */
class ExecutionAutoModeTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration AUTO_FILL_DELAY = Duration.ofSeconds(60);
    private static final Duration MARGIN = Duration.ofSeconds(5);

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);

    @SuppressWarnings("unchecked")
    private ExecutionService service(ExecutionMode mode) {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);
        ExecutionProperties props = new ExecutionProperties(mode, TIMEOUT, AUTO_FILL_DELAY, 15000);
        return new ExecutionService(store, paperWallet, provider, props, new ExitGuard(),
                guardStore, new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction());
    }

    /** A PENDING SELL (no market-clock or stop checks on the fill path) pushed at {@code pushedAt}. */
    private ExecutionRow pendingSellPushedAt(Instant pushedAt) {
        ExecutionRow row = new ExecutionRow(1L, "AAPL", Action.SELL, ExecutionSource.VERDICT, new BigDecimal("2"),
                null, null, new BigDecimal("150"), ExecutionState.PENDING, pushedAt);
        when(store.findPending()).thenReturn(List.of(row));
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markExpired(eq(1L), any())).thenReturn(true);
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("5.25"), new BigDecimal("525"),
                BigDecimal.ZERO, new BigDecimal("530.25"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill("AAPL", Action.SELL,
                new BigDecimal("2"), new BigDecimal("151"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
        return row;
    }

    private static PriceSnapshot withLast(String last) {
        return new PriceSnapshot("AAPL", new BigDecimal(last), new BigDecimal("150"), Instant.now());
    }

    @Test
    void autoLeavesARowYoungerThanTheAutoFillDelayAlone() {
        pendingSellPushedAt(Instant.now().minus(AUTO_FILL_DELAY).plus(MARGIN));
        when(assembler.snapshot("AAPL")).thenReturn(withLast("151"));

        service(ExecutionMode.AUTO).sweep();

        verify(assembler, never()).snapshot(anyString());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void autoFillsARowJustPastTheAutoFillDelayAtTheLastPrice() {
        pendingSellPushedAt(Instant.now().minus(AUTO_FILL_DELAY).minus(MARGIN));
        when(assembler.snapshot("AAPL")).thenReturn(withLast("151"));

        service(ExecutionMode.AUTO).sweep();

        verify(store).markFilled(eq(1L), eq(new BigDecimal("151")), any(), any(), anyLong());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void autoKeepsARowWithoutASnapshotPendingAndTriesAgainOnTheNextSweep() {
        pendingSellPushedAt(Instant.now().minus(AUTO_FILL_DELAY).minus(MARGIN));
        when(assembler.snapshot("AAPL")).thenReturn(null, withLast("151"));
        ExecutionService service = service(ExecutionMode.AUTO);

        service.sweep();

        verify(assembler, times(1)).snapshot("AAPL");
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
        verify(store, never()).markFailed(anyLong(), any(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());

        service.sweep();

        verify(assembler, times(2)).snapshot("AAPL");
        verify(store).markFilled(eq(1L), eq(new BigDecimal("151")), any(), any(), anyLong());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void autoKeepsARowWhoseSnapshotHasNoLastPricePendingAndTriesAgainOnTheNextSweep() {
        pendingSellPushedAt(Instant.now().minus(AUTO_FILL_DELAY).minus(MARGIN));
        when(assembler.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", null, new BigDecimal("150"), Instant.now()), withLast("152"));
        ExecutionService service = service(ExecutionMode.AUTO);

        service.sweep();

        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());

        service.sweep();

        verify(assembler, times(2)).snapshot("AAPL");
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("152")), eq(1L));
    }

    @Test
    void manualNeverFillsARowPastTheAutoFillDelay() {
        pendingSellPushedAt(Instant.now().minus(AUTO_FILL_DELAY).minus(MARGIN));
        when(assembler.snapshot("AAPL")).thenReturn(withLast("151"));
        ExecutionService service = service(ExecutionMode.MANUAL);

        service.sweep();
        service.sweep();

        verify(assembler, never()).snapshot(anyString());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void manualOnlyExpiresARowPastTheTimeoutAndNeverFillsIt() {
        pendingSellPushedAt(Instant.now().minus(TIMEOUT).minus(MARGIN));
        when(assembler.snapshot("AAPL")).thenReturn(withLast("151"));

        service(ExecutionMode.MANUAL).sweep();

        verify(store).markExpired(eq(1L), any());
        verify(assembler, never()).snapshot(anyString());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void manualNeverFillsAPendingBuyEither() {
        ExecutionRow buy = new ExecutionRow(2L, "MSFT", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("1"),
                new BigDecimal("380"), null, new BigDecimal("400"), ExecutionState.PENDING,
                Instant.now().minus(AUTO_FILL_DELAY).minus(MARGIN));
        when(store.findPending()).thenReturn(List.of(buy));
        when(store.find(2L)).thenReturn(Optional.of(buy));
        when(assembler.snapshot("MSFT")).thenReturn(
                new PriceSnapshot("MSFT", new BigDecimal("401"), new BigDecimal("400"), Instant.now()));

        service(ExecutionMode.MANUAL).sweep();

        verify(assembler, never()).snapshot(anyString());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }
}
