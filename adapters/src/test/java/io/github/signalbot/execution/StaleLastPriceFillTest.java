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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO-20261213-1: a BUY is not filled at a last trade older than 15 minutes; SELLs are filled as before. */
class StaleLastPriceFillTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration AUTO_FILL_DELAY = Duration.ofSeconds(60);
    private static final BigDecimal LAST = new BigDecimal("151");

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private ExecutionService service() {
        return new ExecutionService(store, paperWallet, providerOf(gateway),
                new ExecutionProperties(ExecutionMode.AUTO, TIMEOUT, AUTO_FILL_DELAY, 15000), new ExitGuard(),
                guardStore, new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction());
    }

    private ExecutionRow row(long id, Action action, ExecutionSource source, Instant pushedAt) {
        ExecutionRow row = new ExecutionRow(id, "AAPL", action, source, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), ExecutionState.PENDING, pushedAt);
        when(store.find(id)).thenReturn(Optional.of(row));
        when(store.markExpired(eq(id), any())).thenReturn(true);
        when(store.markFilled(eq(id), any(), any(), any(), anyLong())).thenReturn(true);
        return row;
    }

    private void lastTradeAt(Instant ts, Action action) {
        when(assembler.snapshot("AAPL")).thenReturn(new PriceSnapshot("AAPL", LAST, new BigDecimal("150"), ts));
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("5.25"), new BigDecimal("525"),
                BigDecimal.ZERO, new BigDecimal("530.25"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill("AAPL", action,
                new BigDecimal("2"), LAST, fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private static Instant minutesAgo(long minutes) {
        return Instant.now().minus(Duration.ofMinutes(minutes));
    }

    @Test
    void buyAtASixteenMinuteOldTradeGivesNoPriceAndBooksNothing() {
        row(1L, Action.BUY, ExecutionSource.VERDICT, minutesAgo(2));
        lastTradeAt(minutesAgo(16), Action.BUY);

        ExecutionResult result = service().fillAtLastPrice(1L);

        assertThat(result.outcome()).isEqualTo(Outcome.NO_PRICE);
        assertThat(result.state()).isEqualTo(ExecutionState.PENDING);
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markFailed(anyLong(), any(), any());
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void buyAtAOneMinuteOldTradeIsFilledAtLast() {
        row(1L, Action.BUY, ExecutionSource.VERDICT, minutesAgo(2));
        lastTradeAt(minutesAgo(1), Action.BUY);

        ExecutionResult result = service().fillAtLastPrice(1L);

        assertThat(result.outcome()).isEqualTo(Outcome.FILLED);
        assertThat(result.fillPrice()).isEqualByComparingTo(LAST);
        verify(paperWallet).applyAt(any(), eq(LAST), eq(1L));
    }

    @Test
    void buyWithoutATradeTimeIsFilledAsBefore() {
        row(1L, Action.BUY, ExecutionSource.VERDICT, minutesAgo(2));
        lastTradeAt(null, Action.BUY);

        ExecutionResult result = service().fillAtLastPrice(1L);

        assertThat(result.outcome()).isEqualTo(Outcome.FILLED);
        verify(paperWallet).applyAt(any(), eq(LAST), eq(1L));
    }

    @Test
    void verdictSellAtASixteenMinuteOldTradeIsStillFilled() {
        row(2L, Action.SELL, ExecutionSource.VERDICT, minutesAgo(2));
        lastTradeAt(minutesAgo(16), Action.SELL);

        ExecutionResult result = service().fillAtLastPrice(2L);

        assertThat(result.outcome()).isEqualTo(Outcome.FILLED);
        verify(paperWallet).applyAt(any(), eq(LAST), eq(2L));
    }

    @Test
    void exitSellAtASixteenMinuteOldTradeIsStillFilled() {
        row(3L, Action.SELL, ExecutionSource.EXIT, minutesAgo(2));
        lastTradeAt(minutesAgo(16), Action.SELL);

        ExecutionResult result = service().fillAtLastPrice(3L);

        assertThat(result.outcome()).isEqualTo(Outcome.FILLED);
        verify(paperWallet).applyAt(any(), eq(LAST), eq(3L));
    }

    @Test
    void autoSweepKeepsAStaleBuyPendingBeforeTheTimeout() {
        ExecutionRow pending = row(1L, Action.BUY, ExecutionSource.VERDICT, minutesAgo(2));
        when(store.findPending()).thenReturn(List.of(pending));
        lastTradeAt(minutesAgo(16), Action.BUY);

        service().sweep();

        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void autoSweepExpiresAStaleBuyAtTheTimeout() {
        Instant pastTimeout = Instant.now().minus(TIMEOUT).minusMillis(1);
        ExecutionRow pending = row(1L, Action.BUY, ExecutionSource.VERDICT, pastTimeout);
        when(store.findPending()).thenReturn(List.of(pending));
        lastTradeAt(minutesAgo(16), Action.BUY);

        service().sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }
}
