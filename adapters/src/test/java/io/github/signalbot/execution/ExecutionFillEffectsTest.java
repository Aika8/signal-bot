package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What a fill changes around it: a SELL fill (of the whole position) disarms the symbol's exit guard and deletes its
 * stored guard; a BUY fill moves the price-move trigger's reference to the fill price. How a BUY arms the exit guard
 * is deliberately not pinned here.
 */
class ExecutionFillEffectsTest {

    private static final long ID = 1L;
    private static final String SYMBOL = "AAPL";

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

    private void givenPendingRow(Action action, BigDecimal stop) {
        ExecutionRow row = new ExecutionRow(ID, SYMBOL, action, ExecutionSource.VERDICT, new BigDecimal("2"),
                stop, null, new BigDecimal("100"), ExecutionState.PENDING, Instant.now().minusSeconds(10));
        when(store.find(ID)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), eq(ID))).thenAnswer(inv -> new PaperFill(SYMBOL, action,
                new BigDecimal("2"), inv.getArgument(1), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    @Test
    void sellFillDisarmsTheExitGuardAndDeletesTheStoredGuard() {
        exitGuard.arm(SYMBOL, new BigDecimal("90"), null);
        assertTrue(exitGuard.armedSymbols().contains(SYMBOL));
        givenPendingRow(Action.SELL, null);

        ExecutionResult result = service().fill(ID, new BigDecimal("100"));

        assertEquals(Outcome.FILLED, result.outcome());
        assertFalse(exitGuard.armedSymbols().contains(SYMBOL));
        assertFalse(exitGuard.onPrice(SYMBOL, new BigDecimal("80")).isPresent());
        verify(guardStore).delete(SYMBOL);
    }

    @Test
    void buyFillMakesTheFillPriceTheTriggerReference_threePercentAwayFires() {
        // An older reference from which 103 is no move (under 1 %): only the fill price as reference makes it fire.
        triggerEvaluator.setReferencePrice(SYMBOL, new BigDecimal("102.5"), Instant.now());
        givenPendingRow(Action.BUY, new BigDecimal("90"));

        ExecutionResult result = service().fill(ID, new BigDecimal("100"));

        assertEquals(Outcome.FILLED, result.outcome());
        assertTrue(triggerEvaluator.onPriceTick(SYMBOL, new BigDecimal("103"), Instant.now()).isPresent());
    }

    @Test
    void buyFillMakesTheFillPriceTheTriggerReference_twoPercentAwayDoesNotFire() {
        // An older reference from which 102 and 98 are big moves: only the fill price as reference keeps them quiet.
        triggerEvaluator.setReferencePrice(SYMBOL, new BigDecimal("150"), Instant.now());
        givenPendingRow(Action.BUY, new BigDecimal("90"));

        ExecutionResult result = service().fill(ID, new BigDecimal("100"));

        assertEquals(Outcome.FILLED, result.outcome());
        assertFalse(triggerEvaluator.onPriceTick(SYMBOL, new BigDecimal("102"), Instant.now()).isPresent());
        assertFalse(triggerEvaluator.onPriceTick(SYMBOL, new BigDecimal("98"), Instant.now()).isPresent());
    }
}
