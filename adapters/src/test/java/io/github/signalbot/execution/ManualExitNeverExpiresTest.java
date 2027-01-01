package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-013: in MANUAL a protective exit of held shares never expires; it is prompted again until it is answered. */
class ManualExitNeverExpiresTest {

    private static final long ID = 7L;
    private static final String SYMBOL = "AAPL";
    private static final BigDecimal QTY = new BigDecimal("10");
    private static final BigDecimal REF = new BigDecimal("150");
    private static final BigDecimal LAST = new BigDecimal("148.5");
    private static final Instant PUSHED = Instant.parse("2026-12-28T16:00:00Z");

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);
    private final PositionStore positions = mock(PositionStore.class);
    private final MarketClock market = mock(MarketClock.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final MovableClock clock = new MovableClock();
    private ExecutionService service;

    private static final class MovableClock extends Clock {
        private Instant now = PUSHED;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    @BeforeEach
    void wire() {
        when(store.markExpired(anyLong(), any())).thenReturn(true);
        when(market.isOpen(eq(Venue.US), any())).thenReturn(true);
        when(assembler.snapshot(SYMBOL)).thenReturn(new PriceSnapshot(SYMBOL, LAST, null, PUSHED));
        held(true);
        pending(ExecutionSource.EXIT, Action.SELL);
        service = service(ExecutionMode.MANUAL);
    }

    private ExecutionService service(ExecutionMode mode) {
        ExecutionProperties props = new ExecutionProperties(mode, Duration.ofMinutes(30), Duration.ofSeconds(60),
                15000, Duration.ofMinutes(10));
        return new ExecutionService(store, mock(PaperWallet.class), provider(gateway), props, new ExitGuard(),
                mock(PositionGuardStore.class),
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction(), provider(positions), provider(market),
                null, null, null, clock);
    }

    private void pending(ExecutionSource source, Action action) {
        when(store.findPending()).thenReturn(List.of(new ExecutionRow(ID, SYMBOL, action, source, QTY, null, null,
                REF, ExecutionState.PENDING, PUSHED)));
    }

    private void held(boolean held) {
        when(positions.find(SYMBOL)).thenReturn(held
                ? Optional.of(new PaperPositionRow(SYMBOL, null, Venue.US, QTY, REF, Ccy.USD, PUSHED))
                : Optional.empty());
    }

    private void sweepAt(Duration age) {
        clock.now = PUSHED.plus(age);
        service.sweep();
    }

    private void verifyReminders(int count) {
        verify(gateway, times(count)).remindExit(eq(ID), eq(SYMBOL), eq(Action.SELL), eq(QTY), eq(REF), any(), any());
    }

    @Test
    void neverExpiresAndRemindsEveryTenMinutes() {
        for (long s = 0; s <= Duration.ofHours(2).toSeconds(); s += 15) {
            sweepAt(Duration.ofSeconds(s));
        }

        verify(store, never()).markExpired(anyLong(), any());
        verifyReminders(12);
        verify(gateway).remindExit(ID, SYMBOL, Action.SELL, QTY, REF, LAST, Duration.ofMinutes(10));
    }

    @Test
    void noReminderBeforeTheInterval() {
        sweepAt(Duration.ofMinutes(10).minusSeconds(1));

        verifyReminders(0);
    }

    @Test
    void waitsForTheOpenThenRemindsWithinAMinute() {
        when(market.isOpen(eq(Venue.US), any())).thenReturn(false);
        sweepAt(Duration.ofHours(1));
        sweepAt(Duration.ofHours(15));
        verifyReminders(0);
        verify(store, never()).markExpired(anyLong(), any());

        when(market.isOpen(eq(Venue.US), any())).thenReturn(true);
        sweepAt(Duration.ofHours(15).plusMinutes(1));

        verifyReminders(1);
    }

    @Test
    void aFailingMarketClockStillReminds() {
        when(market.isOpen(eq(Venue.US), any())).thenThrow(new IllegalStateException("alpaca down"));

        sweepAt(Duration.ofMinutes(10));

        verifyReminders(1);
    }

    @Test
    void aFailedReminderIsRepeatedAndDoesNotStopTheSweep() {
        doThrow(new IllegalStateException("telegram down")).when(gateway)
                .remindExit(anyLong(), any(), any(), any(), any(), any(), any());

        sweepAt(Duration.ofMinutes(10));
        sweepAt(Duration.ofMinutes(20));

        verifyReminders(2);
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void anUnreadablePositionKeepsTheExit() {
        when(positions.find(SYMBOL)).thenThrow(new IllegalStateException("db down"));

        sweepAt(Duration.ofHours(1));

        verify(store, never()).markExpired(anyLong(), any());
        verifyReminders(1);
    }

    @Test
    void anExitOfSharesNoLongerHeldExpires() {
        held(false);

        sweepAt(Duration.ofMinutes(30));

        verify(store).markExpired(ID, clock.now);
        verifyReminders(0);
    }

    @Test
    void aVerdictSellStillExpires() {
        pending(ExecutionSource.VERDICT, Action.SELL);

        sweepAt(Duration.ofMinutes(30));

        verify(store).markExpired(ID, clock.now);
        verifyReminders(0);
    }
}
