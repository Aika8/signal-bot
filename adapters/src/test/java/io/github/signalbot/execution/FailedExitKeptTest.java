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
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-013: an exit that could not be booked stays PENDING while the shares are held, instead of becoming FAILED. */
class FailedExitKeptTest {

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
    private final PaperWallet wallet = mock(PaperWallet.class);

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
        when(store.markFailed(anyLong(), any(), any())).thenReturn(true);
        when(store.markFilled(anyLong(), any(), any(), any(), anyLong())).thenReturn(true);
        when(wallet.applyAt(any(), any(), anyLong())).thenThrow(new CannotAcquireLockException("deadlock detected"));
        when(market.isOpen(eq(Venue.US), any())).thenReturn(true);
        when(assembler.snapshot(SYMBOL)).thenReturn(new PriceSnapshot(SYMBOL, LAST, null, PUSHED));
        held(true);
        pending(ExecutionSource.EXIT, Action.SELL);
    }

    private ExecutionService service(ExecutionMode mode) {
        ExecutionProperties props = new ExecutionProperties(mode, Duration.ofMinutes(30), Duration.ofSeconds(60),
                15000, Duration.ofMinutes(10));
        return new ExecutionService(store, wallet, provider(gateway), props, new ExitGuard(),
                mock(PositionGuardStore.class),
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction(), provider(positions), provider(market),
                null, null, null, clock);
    }

    private void pending(ExecutionSource source, Action action) {
        ExecutionRow row = new ExecutionRow(ID, SYMBOL, action, source, QTY, null, null, REF, ExecutionState.PENDING,
                PUSHED);
        when(store.findPending()).thenReturn(List.of(row));
        when(store.find(ID)).thenReturn(Optional.of(row));
    }

    private void held(boolean held) {
        when(positions.find(SYMBOL)).thenReturn(held
                ? Optional.of(new PaperPositionRow(SYMBOL, null, Venue.US, QTY, REF, Ccy.USD, PUSHED))
                : Optional.empty());
    }

    @Test
    void inManualTheOperatorMayPressAgain() {
        ExecutionResult result = service(ExecutionMode.MANUAL).fill(ID, LAST);

        assertTrue(result.exitKept());
        assertEquals(ExecutionState.PENDING, result.state());
        assertTrue(result.message().contains("deadlock detected"), result.message());
        assertTrue(result.message().contains("stays open"), result.message());
        verify(store, never()).markFailed(anyLong(), any(), any());
    }

    @Test
    void inAutoItIsTriedAtEverySweepAndTheOperatorIsReminded() {
        ExecutionService service = service(ExecutionMode.AUTO);
        for (int minute = 1; minute <= 21; minute++) {
            clock.now = PUSHED.plus(Duration.ofMinutes(minute));
            service.sweep();
        }

        verify(wallet, times(21)).applyAt(any(), any(), anyLong());
        verify(store, never()).markFailed(anyLong(), any(), any());
        verify(gateway, times(2)).remindExit(eq(ID), eq(SYMBOL), eq(Action.SELL), eq(QTY), eq(REF), any(), any());
    }

    @Test
    void whenTheSharesAreGoneItFailsAsBefore() {
        held(false);

        assertEquals(ExecutionState.FAILED, service(ExecutionMode.MANUAL).fill(ID, LAST).state());
        verify(store).markFailed(eq(ID), any(), any());
    }

    @Test
    void aSellOfAVerdictStillFails() {
        pending(ExecutionSource.VERDICT, Action.SELL);

        assertEquals(ExecutionState.FAILED, service(ExecutionMode.MANUAL).fill(ID, LAST).state());
    }
}
