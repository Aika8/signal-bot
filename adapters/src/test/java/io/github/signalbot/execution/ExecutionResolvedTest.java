package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A row that has left PENDING (EXPIRED, SKIPPED, FAILED, FILLED) is never filled again. */
class ExecutionResolvedTest {

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExecutionGateway gateway = mock(ExecutionGateway.class);
    private final ExitGuard exitGuard = new ExitGuard();
    private final TriggerEvaluator triggerEvaluator =
            new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));

    @SuppressWarnings("unchecked")
    private ExecutionService service(ExecutionMode mode) {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(gateway);
        ExecutionProperties props = new ExecutionProperties(mode, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, exitGuard, guardStore,
                triggerEvaluator, assembler, TransactionOperations.withoutTransaction());
    }

    private static ExecutionRow row(ExecutionState state) {
        return new ExecutionRow(1L, "AAPL", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), state,
                Instant.now().minusSeconds(120));
    }

    private void givenResolved(ExecutionState state) {
        when(store.find(1L)).thenReturn(Optional.of(row(state)));
        // A last price is there, so a missing price can never be the reason nothing is booked.
        when(assembler.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", new BigDecimal("151"), new BigDecimal("150"), Instant.now()));
    }

    private void assertNothingTouched() {
        verifyNoInteractions(paperWallet, guardStore);
        verify(assembler, never()).snapshot(any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(store, never()).recordFee(anyLong(), any());
        verify(store, never()).markFailed(anyLong(), any(), any());
        assertFalse(exitGuard.onPrice("AAPL", new BigDecimal("139")).isPresent());
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionState.class, names = {"EXPIRED", "SKIPPED", "FAILED", "FILLED"})
    void fillOfResolvedRowIsNotPending(ExecutionState state) {
        givenResolved(state);

        ExecutionResult result = service(ExecutionMode.MANUAL).fill(1L, new BigDecimal("151"));

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        assertEquals(state, result.state());
        assertNull(result.fillPrice());
        assertNothingTouched();
    }

    @ParameterizedTest
    @EnumSource(value = ExecutionState.class, names = {"EXPIRED", "SKIPPED", "FAILED", "FILLED"})
    void fillAtLastPriceOfResolvedRowIsNotPending(ExecutionState state) {
        givenResolved(state);

        ExecutionResult result = service(ExecutionMode.AUTO).fillAtLastPrice(1L);

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        assertEquals(state, result.state());
        assertNull(result.fillPrice());
        assertNothingTouched();
    }

    @Test
    void fillOfUnknownIdIsNotFound() {
        when(store.find(99L)).thenReturn(Optional.empty());

        ExecutionResult result = service(ExecutionMode.MANUAL).fill(99L, new BigDecimal("151"));

        assertEquals(Outcome.NOT_FOUND, result.outcome());
        assertNull(result.state());
        assertNothingTouched();
    }

    @Test
    void fillAtLastPriceOfUnknownIdIsNotFound() {
        when(store.find(99L)).thenReturn(Optional.empty());

        ExecutionResult result = service(ExecutionMode.AUTO).fillAtLastPrice(99L);

        assertEquals(Outcome.NOT_FOUND, result.outcome());
        assertNull(result.state());
        assertNothingTouched();
    }
}
