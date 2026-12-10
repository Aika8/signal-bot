package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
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
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A SELL that leaves shares held (D-003 allows a partial SELL) keeps the stored guard and the armed exit guard, so
 * the remaining shares never run without a stop (D-002). A SELL of the whole position clears both, as before.
 */
class PartialSellGuardTest {

    private static final long ID = 21L;
    private static final String SYMBOL = "AAPL";

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final PositionStore positionStore = mock(PositionStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExitGuard exitGuard = new ExitGuard();
    private final FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("100"),
            BigDecimal.ZERO, new BigDecimal("101"), "us-per-share");

    private static ExecutionProperties props() {
        return new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000);
    }

    private static TriggerEvaluator evaluator() {
        return new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ExecutionGateway> noGateway() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }

    @SuppressWarnings("unchecked")
    private ExecutionService serviceWithPositions() {
        ObjectProvider<PositionStore> positions = mock(ObjectProvider.class);
        when(positions.getIfAvailable()).thenReturn(positionStore);
        return new ExecutionService(store, paperWallet, noGateway(), props(), exitGuard, guardStore, evaluator(),
                assembler, TransactionOperations.withoutTransaction(), positions);
    }

    private ExecutionService serviceWithoutPositions() {
        return new ExecutionService(store, paperWallet, noGateway(), props(), exitGuard, guardStore, evaluator(),
                assembler, TransactionOperations.withoutTransaction());
    }

    private void pendingSellBooking(String booked) {
        ExecutionRow row = new ExecutionRow(ID, SYMBOL, Action.SELL, ExecutionSource.VERDICT, new BigDecimal(booked),
                null, null, new BigDecimal("150"), ExecutionState.PENDING, Instant.now().minusSeconds(10));
        when(store.find(ID)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), eq(ID))).thenReturn(new PaperFill(SYMBOL, Action.SELL,
                new BigDecimal(booked), new BigDecimal("151"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
        exitGuard.arm(SYMBOL, new BigDecimal("140"), null);
    }

    private static PaperPositionRow held(String quantity) {
        return new PaperPositionRow(SYMBOL, "US0378331005", Venue.US, new BigDecimal(quantity),
                new BigDecimal("145"), Ccy.USD, Instant.now().minusSeconds(86400));
    }

    @Test
    void sellOfFourOfTenKeepsTheStoredAndArmedGuard() {
        pendingSellBooking("4");
        // The wallet has booked the SELL inside the transaction: 6 of the 10 shares remain.
        when(positionStore.find(SYMBOL)).thenReturn(Optional.of(held("6")));

        ExecutionResult result = serviceWithPositions().fill(ID, new BigDecimal("151"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(guardStore, never()).delete(anyString());
        assertTrue(exitGuard.armedSymbols().contains(SYMBOL), "the remaining 6 shares keep their stop");
    }

    @Test
    void sellOfTheWholePositionDeletesAndDisarms() {
        pendingSellBooking("10");
        when(positionStore.find(SYMBOL)).thenReturn(Optional.empty());

        ExecutionResult result = serviceWithPositions().fill(ID, new BigDecimal("151"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(guardStore).delete(SYMBOL);
        assertFalse(exitGuard.armedSymbols().contains(SYMBOL));
    }

    @Test
    void withoutAPositionSourceEverySellClearsTheGuardAsBefore() {
        pendingSellBooking("4");

        ExecutionResult result = serviceWithoutPositions().fill(ID, new BigDecimal("151"));

        assertEquals(Outcome.FILLED, result.outcome());
        verify(guardStore).delete(SYMBOL);
        assertFalse(exitGuard.armedSymbols().contains(SYMBOL));
    }
}
