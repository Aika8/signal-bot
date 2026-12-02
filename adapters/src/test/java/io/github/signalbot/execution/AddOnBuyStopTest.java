package io.github.signalbot.execution;

import io.github.signalbot.application.risk.StopSource;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.TrailingLevels;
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
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An add-on BUY of a held symbol never moves the stop down (README, D-002). */
class AddOnBuyStopTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal FILL = new BigDecimal("145");
    private static final BigDecimal ATR = new BigDecimal("5");
    private static final BigDecimal TAKE_PROFIT = new BigDecimal("170");

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ExitGuard exitGuard = new ExitGuard();

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore,
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction());
    }

    private void pendingBuy(BigDecimal stop, SizingInfo sizing) {
        ExecutionRow row = new ExecutionRow(1L, SYMBOL, Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                stop, TAKE_PROFIT, FILL, ExecutionState.PENDING, Instant.now().minusSeconds(10), sizing);
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("500"), BigDecimal.ZERO,
                new BigDecimal("501"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill(SYMBOL, Action.BUY,
                new BigDecimal("2"), FILL, fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private static SizingInfo sizing(BigDecimal stop) {
        return new SizingInfo(StopSource.ATR, null, ATR, FILL.subtract(stop), new BigDecimal("10000"), null);
    }

    private void held(String symbol, BigDecimal stop) {
        when(guardStore.findAllGuards()).thenReturn(List.of(
                new StoredGuard(symbol, stop, null, null, null, false, new BigDecimal("5000"))));
    }

    private Optional<ExitSignal> priceAt(String price) {
        return exitGuard.onPrice(SYMBOL, new BigDecimal(price));
    }

    @Test
    void addOnBuyWithALowerStopKeepsTheHeldStop() {
        held(SYMBOL, new BigDecimal("140"));
        pendingBuy(new BigDecimal("130"), sizing(new BigDecimal("130")));

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        verify(guardStore).upsert(SYMBOL, new BigDecimal("140"), TAKE_PROFIT);
        // Trailing levels follow the kept stop: activation = 145 + 2 × (145 − 140).
        TrailingLevels expected = new TrailingLevels(new BigDecimal("155"), ATR, new BigDecimal("0.5"));
        verify(guardStore).saveTrailing(eq(SYMBOL), eq(expected), any());
        assertTrue(priceAt("135").isPresent(), "armed at the old stop 140, not at 130");
    }

    @Test
    void addOnBuyWithoutAtrArmsTheHeldStopToo() {
        held(SYMBOL, new BigDecimal("140"));
        pendingBuy(new BigDecimal("130"), null);

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        verify(guardStore).upsert(SYMBOL, new BigDecimal("140"), TAKE_PROFIT);
        assertTrue(priceAt("135").isPresent(), "armed at the old stop 140, not at 130");
    }

    @Test
    void addOnBuyWithAHigherStopTakesTheNewStop() {
        held(SYMBOL, new BigDecimal("120"));
        pendingBuy(new BigDecimal("130"), sizing(new BigDecimal("130")));

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        verify(guardStore).upsert(SYMBOL, new BigDecimal("130"), TAKE_PROFIT);
        assertTrue(priceAt("129").isPresent());
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("131")).isPresent());
    }

    @Test
    void firstBuyWithoutAStoredGuardUsesItsOwnStop() {
        when(guardStore.findAllGuards()).thenReturn(List.of());
        pendingBuy(new BigDecimal("130"), sizing(new BigDecimal("130")));

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        verify(guardStore).upsert(SYMBOL, new BigDecimal("130"), TAKE_PROFIT);
        TrailingLevels expected = new TrailingLevels(new BigDecimal("175"), ATR, new BigDecimal("0.5"));
        verify(guardStore).saveTrailing(eq(SYMBOL), eq(expected), any());
        assertFalse(priceAt("135").isPresent());
        assertTrue(priceAt("129").isPresent());
    }

    @Test
    void aGuardOfAnotherSymbolIsIgnored() {
        held("MSFT", new BigDecimal("140"));
        pendingBuy(new BigDecimal("130"), sizing(new BigDecimal("130")));

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        verify(guardStore).upsert(SYMBOL, new BigDecimal("130"), TAKE_PROFIT);
        assertFalse(priceAt("135").isPresent());
    }
}
