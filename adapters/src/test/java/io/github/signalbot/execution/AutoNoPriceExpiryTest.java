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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO mode: a PENDING row that never gets a price expires at {@code execution.timeout} instead of waiting for ever. */
class AutoNoPriceExpiryTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration AUTO_FILL_DELAY = Duration.ofSeconds(60);
    private static final Duration MARGIN = Duration.ofSeconds(2);

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);

    @SuppressWarnings("unchecked")
    private ExecutionService autoService() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.AUTO, TIMEOUT, AUTO_FILL_DELAY, 15000);
        return new ExecutionService(store, paperWallet, provider, props, new ExitGuard(),
                guardStore, new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction());
    }

    private ExecutionRow pendingRowPushedAt(Instant pushedAt) {
        ExecutionRow row = new ExecutionRow(1L, "AAPL", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), ExecutionState.PENDING, pushedAt);
        when(store.findPending()).thenReturn(List.of(row));
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markExpired(eq(1L), any())).thenReturn(true);
        return row;
    }

    @Test
    void noPricePastTheTimeoutExpiresInTheSameSweep() {
        pendingRowPushedAt(Instant.now().minus(TIMEOUT).minusMillis(1));
        when(assembler.snapshot("AAPL")).thenReturn(null);

        autoService().sweep();

        verify(store).markExpired(eq(1L), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void snapshotWithoutLastPricePastTheTimeoutAlsoExpires() {
        pendingRowPushedAt(Instant.now().minus(TIMEOUT).minusMillis(1));
        when(assembler.snapshot("AAPL")).thenReturn(new PriceSnapshot("AAPL", null, null, Instant.now()));

        autoService().sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void noPriceBeforeTheTimeoutStaysPending() {
        pendingRowPushedAt(Instant.now().minus(TIMEOUT).plus(MARGIN));
        when(assembler.snapshot("AAPL")).thenReturn(null);

        autoService().sweep();

        verify(store, never()).markExpired(anyLong(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void withAPricePastTheTimeoutTheRowIsStillFilled() {
        pendingRowPushedAt(Instant.now().minus(TIMEOUT).minusMillis(1));
        when(assembler.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", new BigDecimal("151"), new BigDecimal("150"), Instant.now()));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("5.25"), new BigDecimal("525"),
                BigDecimal.ZERO, new BigDecimal("530.25"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill("AAPL", Action.BUY,
                new BigDecimal("2"), new BigDecimal("151"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));

        autoService().sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
        verify(store, never()).markExpired(anyLong(), any());
    }
}
