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

/**
 * The sweeper at the timeout edge. {@code ExecutionService.sweep()} reads {@code Instant.now()} itself (no
 * {@code Clock}), so "just before" is a margin of {@link #MARGIN} rather than one millisecond, and "at" is
 * {@code pushedAt = now - timeout} taken before the sweep runs (the sweep's own now is then at or after the edge).
 */
class ExecutionSweeperTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration AUTO_FILL_DELAY = Duration.ofSeconds(60);
    private static final Duration MARGIN = Duration.ofSeconds(2);

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);
    private final FeeBreakdown fee = new FeeBreakdown(new BigDecimal("5.25"), new BigDecimal("525"),
            BigDecimal.ZERO, new BigDecimal("530.25"), "us-per-share");

    @SuppressWarnings("unchecked")
    private ExecutionSweeper sweeper(ExecutionMode mode) {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);
        ExecutionProperties props = new ExecutionProperties(mode, TIMEOUT, AUTO_FILL_DELAY, 15000);
        ExecutionService service = new ExecutionService(store, paperWallet, provider, props, new ExitGuard(),
                guardStore, new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction());
        return new ExecutionSweeper(service);
    }

    private static ExecutionRow row(ExecutionState state, Instant pushedAt) {
        return new ExecutionRow(1L, "AAPL", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), state, pushedAt);
    }

    private void onlyPending(ExecutionRow row) {
        when(store.findPending()).thenReturn(List.of(row));
        when(store.markExpired(eq(row.id()), any())).thenReturn(true);
    }

    private void lastPriceAndFillSucceed(ExecutionRow pending) {
        when(store.find(1L)).thenReturn(Optional.of(pending));
        when(assembler.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", new BigDecimal("151"), new BigDecimal("150"), Instant.now()));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill("AAPL", Action.BUY,
                new BigDecimal("2"), new BigDecimal("151"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    // --- MANUAL: the timeout edge ---

    @Test
    void manualPendingJustBeforeTimeoutStaysPending() {
        onlyPending(row(ExecutionState.PENDING, Instant.now().minus(TIMEOUT).plus(MARGIN)));

        sweeper(ExecutionMode.MANUAL).sweep();

        verify(store, never()).markExpired(anyLong(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void manualPendingExactlyAtTimeoutExpires() {
        onlyPending(row(ExecutionState.PENDING, Instant.now().minus(TIMEOUT)));

        sweeper(ExecutionMode.MANUAL).sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void manualPendingAfterTimeoutExpires() {
        onlyPending(row(ExecutionState.PENDING, Instant.now().minus(TIMEOUT).minusMillis(1)));

        sweeper(ExecutionMode.MANUAL).sweep();

        verify(store).markExpired(eq(1L), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void expiryIsStampedWithTheSweepTimeNotThePushTime() {
        Instant pushedAt = Instant.now().minus(TIMEOUT);
        onlyPending(row(ExecutionState.PENDING, pushedAt));

        sweeper(ExecutionMode.MANUAL).sweep();

        verify(store).markExpired(eq(1L),
                org.mockito.ArgumentMatchers.argThat(at -> !at.isBefore(pushedAt.plus(TIMEOUT))));
    }

    // --- AUTO: the row is auto-filled at autoFillDelay, before the timeout is ever reached ---

    @Test
    void autoPendingJustBeforeAutoFillDelayStaysPending() {
        ExecutionRow pending = row(ExecutionState.PENDING, Instant.now().minus(AUTO_FILL_DELAY).plus(MARGIN));
        onlyPending(pending);
        // A fill would succeed if attempted, so only the age check keeps the row PENDING.
        lastPriceAndFillSucceed(pending);

        sweeper(ExecutionMode.AUTO).sweep();

        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void autoPendingAtAutoFillDelayIsFilledAtLastPrice() {
        ExecutionRow pending = row(ExecutionState.PENDING, Instant.now().minus(AUTO_FILL_DELAY));
        onlyPending(pending);
        lastPriceAndFillSucceed(pending);

        sweeper(ExecutionMode.AUTO).sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void autoPendingPastTheTimeoutIsFilledNotExpired() {
        ExecutionRow pending = row(ExecutionState.PENDING, Instant.now().minus(TIMEOUT).minusMillis(1));
        onlyPending(pending);
        lastPriceAndFillSucceed(pending);

        sweeper(ExecutionMode.AUTO).sweep();

        verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(1L));
        verify(store, never()).markExpired(anyLong(), any());
    }

    // --- FILLED is never touched ---

    @Test
    void filledRowLongPastTheTimeoutIsNeverTouched() {
        // The store only hands PENDING rows to the sweeper; a FILLED one is never in that list.
        when(store.findPending()).thenReturn(List.of());
        when(store.find(1L)).thenReturn(Optional.of(
                row(ExecutionState.FILLED, Instant.now().minus(TIMEOUT).minus(Duration.ofHours(1)))));

        sweeper(ExecutionMode.MANUAL).sweep();
        sweeper(ExecutionMode.AUTO).sweep();

        verify(store, never()).markExpired(anyLong(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void manualRowFilledBetweenReadAndExpiryStaysFilled() {
        // Read as PENDING, filled by a Telegram reply before the UPDATE: the conditional UPDATE matches 0 rows.
        when(store.findPending()).thenReturn(List.of(row(ExecutionState.PENDING, Instant.now().minus(TIMEOUT))));
        when(store.markExpired(eq(1L), any())).thenReturn(false);

        sweeper(ExecutionMode.MANUAL).sweep();

        verify(store).markExpired(eq(1L), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
    }

    @Test
    void autoRowFilledBetweenReadAndFillIsNotFilledAgain() {
        // Read as PENDING by findPending, but already FILLED when fillAtLastPrice re-reads it. Price, markFilled
        // and the wallet would all succeed, so only the PENDING re-read guard keeps the row from a second fill.
        ExecutionRow pending = row(ExecutionState.PENDING, Instant.now().minus(TIMEOUT));
        when(store.findPending()).thenReturn(List.of(pending));
        lastPriceAndFillSucceed(pending);
        when(store.find(1L)).thenReturn(Optional.of(row(ExecutionState.FILLED, Instant.now().minus(TIMEOUT))));

        sweeper(ExecutionMode.AUTO).sweep();

        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).markExpired(anyLong(), any());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }
}
