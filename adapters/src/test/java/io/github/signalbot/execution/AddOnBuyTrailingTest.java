package io.github.signalbot.execution;

import io.github.signalbot.application.risk.StopSource;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.application.trigger.TrailingSnapshot;
import io.github.signalbot.application.trigger.TrailingState;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An add-on BUY of a position whose trailing take-profit is armed keeps the held trailing levels and state, and the
 * guard's risk_kzt becomes the sum of both BUYs' 1R (AUTO-20261201-23, DECISIONS.md backlog bullet).
 */
class AddOnBuyTrailingTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal HELD_STOP = new BigDecimal("140");
    private static final BigDecimal ADD_ON_STOP = new BigDecimal("150");
    private static final BigDecimal FILL = new BigDecimal("158");
    private static final BigDecimal ATR = new BigDecimal("4");
    private static final BigDecimal TAKE_PROFIT = new BigDecimal("190");
    /** The first BUY's levels: entry 145, stop 140 → activation 155, offset 5, spread 0.5. */
    private static final TrailingLevels HELD = new TrailingLevels(new BigDecimal("155"), new BigDecimal("5"),
            new BigDecimal("0.5"));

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

    private void pendingAddOn(BigDecimal riskKzt) {
        SizingInfo sizing = new SizingInfo(StopSource.ATR, null, ATR, FILL.subtract(ADD_ON_STOP), riskKzt, null);
        ExecutionRow row = new ExecutionRow(1L, SYMBOL, Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                ADD_ON_STOP, TAKE_PROFIT, FILL, ExecutionState.PENDING, Instant.now().minusSeconds(10), sizing);
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("500"), BigDecimal.ZERO,
                new BigDecimal("501"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenReturn(new PaperFill(SYMBOL, Action.BUY,
                new BigDecimal("2"), FILL, fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private void stored(TrailingLevels trailing, BigDecimal best, boolean activated, BigDecimal riskKzt) {
        when(guardStore.findAllGuards()).thenReturn(List.of(
                new StoredGuard(SYMBOL, HELD_STOP, null, trailing, best, activated, riskKzt)));
        if (trailing != null) {
            exitGuard.restore(SYMBOL, HELD_STOP, trailing, best, activated);
        } else {
            exitGuard.arm(SYMBOL, HELD_STOP, null);
        }
    }

    private Optional<ExitSignal> priceAt(String price) {
        return exitGuard.onPrice(SYMBOL, new BigDecimal(price));
    }

    @Test
    void anActivatedTrailingExitStaysActivatedWithItsBestPrice() {
        stored(HELD, new BigDecimal("160"), true, new BigDecimal("5000"));
        pendingAddOn(new BigDecimal("10000"));

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        verify(guardStore).upsert(SYMBOL, ADD_ON_STOP, TAKE_PROFIT);
        verify(guardStore).saveTrailing(SYMBOL, HELD, new BigDecimal("15000"));
        verify(guardStore).saveTrailingState(SYMBOL, new TrailingSnapshot(HELD, new BigDecimal("160"), true));
        assertEquals(Optional.of(new TrailingState(new BigDecimal("160"), true)), exitGuard.state(SYMBOL));
        ExitSignal exit = priceAt("154.9").orElseThrow();
        assertEquals(ExitType.EXIT_TRAIL, exit.type(), "160 − 5 = 155: the held trailing exit fires");
    }

    @Test
    void theArmedGuardsNewerBestPriceIsKept() {
        stored(HELD, new BigDecimal("160"), true, new BigDecimal("5000"));
        priceAt("162"); // the in-memory guard saw a new best the store has not caught up with
        pendingAddOn(new BigDecimal("10000"));

        service().fill(1L, FILL);

        verify(guardStore).saveTrailingState(SYMBOL, new TrailingSnapshot(HELD, new BigDecimal("162"), true));
        assertEquals(Optional.of(new TrailingState(new BigDecimal("162"), true)), exitGuard.state(SYMBOL));
    }

    @Test
    void aTrailingExitNotYetActivatedKeepsTheHeldActivationLevel() {
        stored(HELD, null, false, new BigDecimal("5000"));
        pendingAddOn(new BigDecimal("10000"));

        service().fill(1L, FILL);

        // Re-armed from the add-on, activation would be 158 + 2 × (158 − 150) = 174.
        verify(guardStore).saveTrailing(SYMBOL, HELD, new BigDecimal("15000"));
        verify(guardStore, never()).saveTrailingState(eq(SYMBOL), any(TrailingSnapshot.class));
        assertEquals(Optional.of(new TrailingState(null, false)), exitGuard.state(SYMBOL));
        assertTrue(priceAt("155").isEmpty());
        assertEquals(Optional.of(new TrailingState(new BigDecimal("155"), true)), exitGuard.state(SYMBOL));
    }

    @Test
    void theStopStillMovesUpUnderTheKeptTrailingExit() {
        stored(HELD, new BigDecimal("160"), true, new BigDecimal("5000"));
        pendingAddOn(new BigDecimal("10000"));

        service().fill(1L, FILL);

        assertEquals(ExitType.EXIT_STOP, priceAt("150").orElseThrow().type(), "the add-on's higher stop 150");
    }

    @Test
    void anUnknownHeldRiskLeavesTheGuardRiskUnknown() {
        stored(HELD, new BigDecimal("160"), true, null);
        pendingAddOn(new BigDecimal("10000"));

        service().fill(1L, FILL);

        verify(guardStore).saveTrailing(SYMBOL, HELD, null);
    }

    @Test
    void aHeldGuardWithoutTrailingGetsTheAddOnsLevels() {
        stored(null, null, false, new BigDecimal("5000"));
        pendingAddOn(new BigDecimal("10000"));

        service().fill(1L, FILL);

        // Nothing to keep: activation 158 + 2 × (158 − 150) = 174, offset 4, spread 0.4; risk is the add-on's own.
        TrailingLevels fresh = new TrailingLevels(new BigDecimal("174"), ATR, new BigDecimal("0.4"));
        verify(guardStore).saveTrailing(SYMBOL, fresh, new BigDecimal("10000"));
        assertEquals(Optional.of(new TrailingState(null, false)), exitGuard.state(SYMBOL));
    }

    /** Levels as {@code TrailingPolicy} computes them in memory: more decimals than the NUMERIC(20, 6) columns. */
    private static final TrailingLevels ARMED_FINE = new TrailingLevels(new BigDecimal("155.1234567"),
            new BigDecimal("4.1234567"), new BigDecimal("0.41234567"));
    /** The same levels as the row stores them, rounded to the columns' scale. */
    private static final TrailingLevels STORED_FINE = new TrailingLevels(new BigDecimal("155.123457"),
            new BigDecimal("4.123457"), new BigDecimal("0.412346"));

    private void storedFine(BigDecimal best, boolean activated) {
        when(guardStore.findAllGuards()).thenReturn(List.of(
                new StoredGuard(SYMBOL, HELD_STOP, null, STORED_FINE, best, activated, new BigDecimal("5000"))));
        exitGuard.restore(SYMBOL, HELD_STOP, ARMED_FINE, best, activated);
    }

    @Test
    void theArmedGuardsNewerBestPriceIsKeptWhenItsLevelsHaveMoreDecimalsThanTheRow() {
        storedFine(new BigDecimal("160"), true);
        priceAt("162");
        pendingAddOn(new BigDecimal("10000"));

        service().fill(1L, FILL);

        verify(guardStore).saveTrailingState(SYMBOL,
                new TrailingSnapshot(STORED_FINE, new BigDecimal("162"), true));
        assertEquals(Optional.of(new TrailingState(new BigDecimal("162"), true)), exitGuard.state(SYMBOL));
    }

    @Test
    void anActivationTheStoreHasNotCaughtUpWithIsKeptWhenTheLevelsHaveMoreDecimalsThanTheRow() {
        storedFine(null, false);
        assertTrue(priceAt("156").isEmpty()); // above 155.1234567: the in-memory guard activates
        pendingAddOn(new BigDecimal("10000"));

        service().fill(1L, FILL);

        verify(guardStore).saveTrailingState(SYMBOL,
                new TrailingSnapshot(STORED_FINE, new BigDecimal("156"), true));
        assertEquals(Optional.of(new TrailingState(new BigDecimal("156"), true)), exitGuard.state(SYMBOL));
    }
}
