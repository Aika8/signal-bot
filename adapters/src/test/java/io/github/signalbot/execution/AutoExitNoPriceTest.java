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

/** AUTO mode: a protective EXIT SELL without a price is kept PENDING past the timeout; VERDICT rows still expire. */
class AutoExitNoPriceTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration AUTO_FILL_DELAY = Duration.ofSeconds(60);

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

    private void givenPendingRow(ExecutionSource source, Action action, BigDecimal stop) {
        ExecutionRow row = new ExecutionRow(1L, "AAPL", action, source, new BigDecimal("2"),
                stop, null, new BigDecimal("100"), ExecutionState.PENDING,
                Instant.now().minus(Duration.ofMinutes(31)), null);
        when(store.findPending()).thenReturn(List.of(row));
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markExpired(eq(1L), any())).thenReturn(true);
    }

    @Test
    void exitSellWithoutPricePastTheTimeoutStaysPendingAndFillsWhenAPriceComes() {
        givenPendingRow(ExecutionSource.EXIT, Action.SELL, null);
        when(assembler.snapshot("AAPL")).thenReturn(null);
        ExecutionService service = autoService();

        service.sweep();

        verify(store, never()).markExpired(anyLong(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());

        when(assembler.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", new BigDecimal("95"), new BigDecimal("100"), Instant.now()));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("1"),
                BigDecimal.ZERO, new BigDecimal("2"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill("AAPL", Action.SELL,
                new BigDecimal("2"), new BigDecimal("95"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));

        service.sweep();

        verify(store).markFilled(eq(1L), eq(new BigDecimal("95")), any(), any(), anyLong());
        verify(paperWallet).applyAt(any(), eq(new BigDecimal("95")), eq(1L));
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void verdictSellWithoutPricePastTheTimeoutStillExpires() {
        givenPendingRow(ExecutionSource.VERDICT, Action.SELL, null);
        when(assembler.snapshot("AAPL")).thenReturn(null);

        autoService().sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void verdictBuyWithoutPricePastTheTimeoutStillExpires() {
        givenPendingRow(ExecutionSource.VERDICT, Action.BUY, new BigDecimal("90"));
        when(assembler.snapshot("AAPL")).thenReturn(null);

        autoService().sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }
}
