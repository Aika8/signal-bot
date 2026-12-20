package io.github.signalbot.execution;

import io.github.signalbot.application.risk.StopSource;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.application.trigger.TrailingSnapshot;
import io.github.signalbot.application.trigger.TrailingState;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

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
 * A BUY of a symbol whose stored guard row outlived its position (no shares in {@link PositionStore}) is a first BUY:
 * it arms its own stop, trailing levels and risk_kzt from its fill, and keeps nothing from the stale row
 * (AUTO-20261220-12).
 */
class StaleGuardRowBuyTest {

    private static final String SYMBOL = "AAPL";
    /** The stale row's stop: above the BUY's own stop and above its fill. */
    private static final BigDecimal STALE_STOP = new BigDecimal("160");
    private static final BigDecimal STOP = new BigDecimal("150");
    private static final BigDecimal FILL = new BigDecimal("158");
    private static final BigDecimal ATR = new BigDecimal("4");
    private static final BigDecimal TAKE_PROFIT = new BigDecimal("190");
    private static final BigDecimal RISK = new BigDecimal("10000");
    private static final TrailingLevels STALE_LEVELS = new TrailingLevels(new BigDecimal("155"), new BigDecimal("5"),
            new BigDecimal("0.5"));
    /** From this BUY's own fill: activation 158 + 2 × (158 − 150) = 174, offset ATR 4, spread 0.4. */
    private static final TrailingLevels FRESH = new TrailingLevels(new BigDecimal("174"), ATR, new BigDecimal("0.4"));

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final PositionStore positionStore = mock(PositionStore.class);
    private final ExitGuard exitGuard = new ExitGuard();
    /** Set when the wallet booked the BUY: from then on the position store holds this fill's shares. */
    private final AtomicBoolean booked = new AtomicBoolean();

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> gateway = mock(ObjectProvider.class);
        ObjectProvider<PositionStore> positions = mock(ObjectProvider.class);
        when(positions.getIfAvailable()).thenReturn(positionStore);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, gateway, props, exitGuard, guardStore,
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction(), positions);
    }

    private void pendingBuy() {
        SizingInfo sizing = new SizingInfo(StopSource.ATR, null, ATR, FILL.subtract(STOP), RISK, null);
        ExecutionRow row = new ExecutionRow(1L, SYMBOL, Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                STOP, TAKE_PROFIT, FILL, ExecutionState.PENDING, Instant.now().minusSeconds(10), sizing);
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("500"), BigDecimal.ZERO,
                new BigDecimal("501"), "us-per-share");
        when(paperWallet.applyAt(any(), any(), any())).thenAnswer(inv -> {
            booked.set(true);
            return new PaperFill(SYMBOL, Action.BUY, new BigDecimal("2"), FILL, fee, BigDecimal.ZERO,
                    BigDecimal.ZERO, Instant.now());
        });
    }

    private void staleRow() {
        when(guardStore.findAllGuards()).thenReturn(List.of(new StoredGuard(SYMBOL, STALE_STOP, null, STALE_LEVELS,
                new BigDecimal("170"), true, new BigDecimal("5000"))));
    }

    private static Optional<PaperPositionRow> position(String quantity) {
        return Optional.of(new PaperPositionRow(SYMBOL, "US0378331005", Venue.US, new BigDecimal(quantity),
                new BigDecimal("145"), Ccy.USD, Instant.now().minusSeconds(3600)));
    }

    /** Nothing held before the wallet books the BUY; the BUY's own 2 shares after it. */
    private void heldOnlyAfterBooking(Optional<PaperPositionRow> before) {
        when(positionStore.find(SYMBOL)).thenAnswer(inv -> booked.get() ? position("2") : before);
    }

    private void assertArmedAsFirstBuy() {
        verify(guardStore).upsert(SYMBOL, STOP, TAKE_PROFIT);
        verify(guardStore).saveTrailing(SYMBOL, FRESH, RISK);
        verify(guardStore, never()).saveTrailingState(eq(SYMBOL), any(TrailingSnapshot.class));
        assertEquals(Optional.of(new TrailingState(null, false)), exitGuard.state(SYMBOL));
        assertTrue(exitGuard.onPrice(SYMBOL, new BigDecimal("164")).isEmpty(),
                "the stale activated trailing exit (best 170 − 5 = 165) is not kept");
        assertEquals(ExitType.EXIT_STOP, exitGuard.onPrice(SYMBOL, STOP).orElseThrow().type(), "the BUY's own stop");
    }

    @Test
    void aStaleRowWithNoPositionIsIgnored() {
        staleRow();
        heldOnlyAfterBooking(Optional.empty());
        pendingBuy();

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome(),
                "not refused against the stale stop 160");

        assertArmedAsFirstBuy();
    }

    @Test
    void aStaleRowWithAZeroQuantityPositionIsIgnored() {
        staleRow();
        heldOnlyAfterBooking(position("0"));
        pendingBuy();

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        assertArmedAsFirstBuy();
    }

    @Test
    void aRowOfAHeldPositionStillKeepsItsStopAndTrailingState() {
        when(guardStore.findAllGuards()).thenReturn(List.of(new StoredGuard(SYMBOL, new BigDecimal("152"), null,
                STALE_LEVELS, new BigDecimal("160"), true, new BigDecimal("5000"))));
        when(positionStore.find(SYMBOL)).thenReturn(position("3"));
        pendingBuy();

        assertEquals(Outcome.FILLED, service().fill(1L, FILL).outcome());

        verify(guardStore).upsert(SYMBOL, new BigDecimal("152"), TAKE_PROFIT);
        verify(guardStore).saveTrailing(SYMBOL, STALE_LEVELS, new BigDecimal("15000"));
        verify(guardStore).saveTrailingState(SYMBOL, new TrailingSnapshot(STALE_LEVELS, new BigDecimal("160"), true));
    }
}
