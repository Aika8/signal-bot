package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionStore;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO mode: a BUY is not filled while the US market is closed; SELLs are filled at any hour. */
class AutoBuyMarketClosedTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration AUTO_FILL_DELAY = Duration.ofSeconds(60);
    private static final Duration MARGIN = Duration.ofSeconds(5);

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);
    private final MarketClock clock = mock(MarketClock.class);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private ExecutionProperties autoProps() {
        return new ExecutionProperties(ExecutionMode.AUTO, TIMEOUT, AUTO_FILL_DELAY, 15000);
    }

    private TriggerEvaluator triggerEvaluator() {
        return new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));
    }

    private ExecutionService serviceWith(ObjectProvider<MarketClock> clockProvider) {
        return new ExecutionService(store, paperWallet, providerOf(gateway), autoProps(), new ExitGuard(), guardStore,
                triggerEvaluator(), assembler, TransactionOperations.withoutTransaction(),
                providerOf((PositionStore) null), clockProvider);
    }

    private ExecutionService serviceWithClock() {
        return serviceWith(providerOf(clock));
    }

    private ExecutionRow row(long id, Action action, ExecutionSource source, Instant pushedAt) {
        ExecutionRow row = new ExecutionRow(id, "AAPL", action, source, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), ExecutionState.PENDING, pushedAt);
        when(store.find(id)).thenReturn(Optional.of(row));
        when(store.markExpired(eq(id), any())).thenReturn(true);
        when(store.markFilled(eq(id), any(), any(), any(), anyLong())).thenReturn(true);
        return row;
    }

    private void givenPendingRows(ExecutionRow... rows) {
        when(store.findPending()).thenReturn(List.of(rows));
    }

    private void priceAndWallet(Action action) {
        when(assembler.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", new BigDecimal("151"), new BigDecimal("150"), Instant.now()));
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("5.25"), new BigDecimal("525"),
                BigDecimal.ZERO, new BigDecimal("530.25"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill("AAPL", action,
                new BigDecimal("2"), new BigDecimal("151"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private static Instant pastDelay() {
        return Instant.now().minus(AUTO_FILL_DELAY).minus(MARGIN);
    }

    private static Instant pastTimeout() {
        return Instant.now().minus(TIMEOUT).minusMillis(1);
    }

    @Test
    void closedMarketBuyPastTheDelayIsNotFilledAndStaysPending() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastDelay()));
        priceAndWallet(Action.BUY);
        when(clock.isOpen(eq(Venue.US), any())).thenReturn(false);

        serviceWithClock().sweep();

        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void closedMarketBuyPastTheTimeoutIsExpired() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastTimeout()));
        priceAndWallet(Action.BUY);
        when(clock.isOpen(eq(Venue.US), any())).thenReturn(false);

        serviceWithClock().sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void openMarketBuyIsFilled() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastDelay()));
        priceAndWallet(Action.BUY);
        when(clock.isOpen(eq(Venue.US), any())).thenReturn(true);

        serviceWithClock().sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void exitSellIsFilledWhileTheMarketIsClosed() {
        givenPendingRows(row(2L, Action.SELL, ExecutionSource.EXIT, pastDelay()));
        priceAndWallet(Action.SELL);
        when(clock.isOpen(any(), any())).thenReturn(false);

        serviceWithClock().sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(2L));
    }

    @Test
    void verdictSellIsFilledWhileTheMarketIsClosed() {
        givenPendingRows(row(3L, Action.SELL, ExecutionSource.VERDICT, pastDelay()));
        priceAndWallet(Action.SELL);
        when(clock.isOpen(any(), any())).thenReturn(false);

        serviceWithClock().sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(3L));
    }

    @Test
    void sellIsFilledWhileTheMarketIsOpen() {
        givenPendingRows(row(2L, Action.SELL, ExecutionSource.EXIT, pastDelay()));
        priceAndWallet(Action.SELL);
        when(clock.isOpen(any(), any())).thenReturn(true);

        serviceWithClock().sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(2L));
    }

    @Test
    void clockThatThrowsMeansTheBuyIsNotFilledNow() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastDelay()));
        priceAndWallet(Action.BUY);
        when(clock.isOpen(any(), any())).thenThrow(new IllegalStateException("clock down"));

        serviceWithClock().sweep();

        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void clockThatThrowsPastTheTimeoutExpiresTheBuy() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastTimeout()));
        priceAndWallet(Action.BUY);
        when(clock.isOpen(any(), any())).thenThrow(new IllegalStateException("clock down"));

        serviceWithClock().sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void clockThatThrowsStillLetsASellFill() {
        givenPendingRows(row(2L, Action.SELL, ExecutionSource.EXIT, pastDelay()));
        priceAndWallet(Action.SELL);
        when(clock.isOpen(any(), any())).thenThrow(new IllegalStateException("clock down"));

        serviceWithClock().sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(2L));
    }

    @Test
    void clockIsAskedAtMostOncePerSweep() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastDelay()),
                row(4L, Action.BUY, ExecutionSource.VERDICT, pastDelay()),
                row(5L, Action.BUY, ExecutionSource.VERDICT, pastDelay()));
        priceAndWallet(Action.BUY);
        when(clock.isOpen(eq(Venue.US), any())).thenReturn(false);

        serviceWithClock().sweep();

        verify(clock, times(1)).isOpen(any(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void clockIsNotAskedWhenNoBuyIsDue() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, Instant.now()),
                row(2L, Action.SELL, ExecutionSource.EXIT, pastDelay()));
        priceAndWallet(Action.SELL);

        serviceWithClock().sweep();

        verify(clock, never()).isOpen(any(), any());
    }

    @Test
    void noClockBeanFillsTheBuyAsBefore() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastDelay()));
        priceAndWallet(Action.BUY);

        serviceWith(providerOf((MarketClock) null)).sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
    }

    @Test
    void oldConstructorFillsTheBuyAsBefore() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastDelay()));
        priceAndWallet(Action.BUY);

        new ExecutionService(store, paperWallet, providerOf(gateway), autoProps(), new ExitGuard(), guardStore,
                triggerEvaluator(), assembler, TransactionOperations.withoutTransaction()).sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
    }

    @Test
    void manualModeIgnoresTheClock() {
        givenPendingRows(row(1L, Action.BUY, ExecutionSource.VERDICT, pastTimeout()));
        when(clock.isOpen(any(), any())).thenReturn(true);
        ExecutionProperties manual = new ExecutionProperties(ExecutionMode.MANUAL, TIMEOUT, AUTO_FILL_DELAY, 15000);

        new ExecutionService(store, paperWallet, providerOf(gateway), manual, new ExitGuard(), guardStore,
                triggerEvaluator(), assembler, TransactionOperations.withoutTransaction(),
                providerOf((PositionStore) null), providerOf(clock)).sweep();

        verify(clock, never()).isOpen(any(), any());
        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }
}
