package io.github.signalbot.execution;

import io.github.signalbot.application.risk.StopSource;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.application.trigger.TrailingSnapshot;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.PaperFill;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The trailing take-profit a fill arms (D-004): R is measured from the fill price, not the verdict's entry; a BUY
 * without ATR arms the stop only; a SELL fill of the whole position disarms the symbol.
 */
class TrailingArmingTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal ENTRY = new BigDecimal("100");
    private static final BigDecimal STOP = new BigDecimal("96");
    private static final BigDecimal FILL = new BigDecimal("101");
    private static final BigDecimal ATR = new BigDecimal("2");
    private static final BigDecimal RISK_KZT = new BigDecimal("5000");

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

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore,
                triggerEvaluator, assembler, TransactionOperations.withoutTransaction());
    }

    /** A BUY verdict with entry 100 and stop 96 (1R = 4 at the entry), sized with the given ATR. */
    private void givenPendingBuy(long id, BigDecimal atr) {
        SizingInfo sizing = new SizingInfo(StopSource.CLAUDE, STOP, atr, ENTRY.subtract(STOP), RISK_KZT,
                new BigDecimal("2"));
        givenPending(new ExecutionRow(id, SYMBOL, Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                STOP, new BigDecimal("120"), ENTRY, ExecutionState.PENDING, Instant.now().minusSeconds(10), sizing));
    }

    private void givenPending(ExecutionRow row) {
        when(store.find(row.id())).thenReturn(Optional.of(row));
        when(store.markFilled(eq(row.id()), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), eq(row.id()))).thenAnswer(inv -> new PaperFill(SYMBOL, row.action(),
                row.quantity(), inv.getArgument(1), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private static void assertSame(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
    }

    @Test
    void buyFillArmsTrailingFromTheFillPrice() {
        givenPendingBuy(1L, ATR);

        ExecutionResult result = service().fill(1L, FILL);

        assertEquals(Outcome.FILLED, result.outcome());
        TrailingSnapshot snapshot = exitGuard.snapshot(SYMBOL).orElseThrow();
        // R = fill − stop = 5 → activation 101 + 2 × 5 = 111 (not 100 + 2 × 4 = 108 from the verdict's entry).
        assertSame("111", snapshot.levels().activation());
        assertSame("2", snapshot.levels().offset());
        assertSame("0.2", snapshot.levels().spread());
        assertFalse(snapshot.activated());
        assertNull(snapshot.best());
    }

    @Test
    void buyFillStoresTheSameLevelsAndTheStop() {
        givenPendingBuy(1L, ATR);

        service().fill(1L, FILL);

        ArgumentCaptor<TrailingLevels> stored = ArgumentCaptor.forClass(TrailingLevels.class);
        verify(guardStore).upsert(eq(SYMBOL), eq(STOP), any());
        verify(guardStore).saveTrailing(eq(SYMBOL), stored.capture(), eq(RISK_KZT));
        assertSame("111", stored.getValue().activation());
        assertSame("2", stored.getValue().offset());
        assertSame("0.2", stored.getValue().spread());
    }

    @Test
    void armedTrailingActivatesAtTheFillBasedLevelAndFiresOnThePullback() {
        givenPendingBuy(1L, ATR);
        service().fill(1L, FILL);

        // 108 (entry-based activation) and 110.9 are below 111: no activation, nothing fires.
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("108")).isPresent());
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("110.9")).isPresent());
        assertFalse(exitGuard.state(SYMBOL).orElseThrow().activated());

        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("111")).isPresent());
        assertTrue(exitGuard.state(SYMBOL).orElseThrow().activated());
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("113")).isPresent());
        // 111 is not below best − offset = 111; 110.9 is.
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("111")).isPresent());
        ExitSignal exit = exitGuard.onPrice(SYMBOL, new BigDecimal("110.9")).orElseThrow();
        assertEquals(ExitType.EXIT_TRAIL, exit.type());
    }

    @Test
    void stopStaysArmedBesideTheTrailing() {
        givenPendingBuy(1L, ATR);
        service().fill(1L, FILL);

        ExitSignal exit = exitGuard.onPrice(SYMBOL, new BigDecimal("95.9")).orElseThrow();

        assertEquals(ExitType.EXIT_STOP, exit.type());
        assertSame("96", exit.level());
    }

    @Test
    void buyWithoutAtrArmsTheStopOnly() {
        givenPendingBuy(1L, null);

        ExecutionResult result = service().fill(1L, FILL);

        assertEquals(Outcome.FILLED, result.outcome());
        assertTrue(exitGuard.armedSymbols().contains(SYMBOL));
        assertTrue(exitGuard.snapshot(SYMBOL).isEmpty());
        assertTrue(exitGuard.state(SYMBOL).isEmpty());
        verify(guardStore).saveTrailing(eq(SYMBOL), isNull(), eq(RISK_KZT));
        // No take-profit of any kind: far above the fill nothing fires; the stop still does.
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("130")).isPresent());
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("120")).isPresent());
        assertEquals(ExitType.EXIT_STOP, exitGuard.onPrice(SYMBOL, new BigDecimal("95")).orElseThrow().type());
    }

    @Test
    void buyWithoutSizingFactsArmsTheStopOnly() {
        givenPending(new ExecutionRow(1L, SYMBOL, Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                STOP, new BigDecimal("120"), ENTRY, ExecutionState.PENDING, Instant.now().minusSeconds(10)));

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        assertTrue(exitGuard.armedSymbols().contains(SYMBOL));
        assertTrue(exitGuard.snapshot(SYMBOL).isEmpty());
        assertEquals(ExitType.EXIT_STOP, exitGuard.onPrice(SYMBOL, new BigDecimal("95")).orElseThrow().type());
    }

    @Test
    void sellFillDisarmsTheTrailing() {
        givenPendingBuy(1L, ATR);
        ExecutionService service = service();
        service.fill(1L, FILL);
        assertTrue(exitGuard.snapshot(SYMBOL).isPresent());
        givenPending(new ExecutionRow(2L, SYMBOL, Action.SELL, ExecutionSource.VERDICT, new BigDecimal("2"),
                null, null, new BigDecimal("105"), ExecutionState.PENDING, Instant.now().minusSeconds(10)));

        ExecutionResult result = service.fill(2L, new BigDecimal("105"));

        assertEquals(Outcome.FILLED, result.outcome());
        assertFalse(exitGuard.armedSymbols().contains(SYMBOL));
        assertTrue(exitGuard.snapshot(SYMBOL).isEmpty());
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("112")).isPresent());
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("90")).isPresent());
        verify(guardStore).delete(SYMBOL);
    }
}
