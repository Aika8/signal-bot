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
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The execution row records the quantity the paper wallet actually booked: a SELL of more than is held is capped
 * by the wallet (D-003), and {@code executions.fill_quantity} must agree with {@code paper_trade.quantity}.
 */
class ExecutionFillQuantityTest {

    private static final long ID = 9L;

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("100"),
            BigDecimal.ZERO, new BigDecimal("101"), "us-per-share");

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        return new ExecutionService(store, paperWallet, provider, props, new ExitGuard(), guardStore,
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction());
    }

    private static ExecutionRow sell(ExecutionState state) {
        return new ExecutionRow(ID, "AAPL", Action.SELL, ExecutionSource.VERDICT, new BigDecimal("50"),
                null, null, new BigDecimal("150"), state, Instant.now().minusSeconds(10));
    }

    @Test
    void cappedSellWritesTheBookedQuantityAfterThePaperFill() {
        when(store.find(ID)).thenReturn(Optional.of(sell(ExecutionState.PENDING)));
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), eq(ID))).thenReturn(new PaperFill("AAPL", Action.SELL,
                new BigDecimal("20"), new BigDecimal("151"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));

        ExecutionResult result = service().fill(ID, new BigDecimal("151"));

        assertEquals(Outcome.FILLED, result.outcome());
        InOrder order = inOrder(store, paperWallet);
        order.verify(store).markFilled(eq(ID), eq(new BigDecimal("151")), eq(new BigDecimal("50")), any(),
                anyLong());
        order.verify(paperWallet).applyAt(any(), eq(new BigDecimal("151")), eq(ID));
        order.verify(store).setFillQuantity(ID, new BigDecimal("20"));
    }

    @Test
    void losingTheFillRaceWritesNoQuantity() {
        when(store.find(ID)).thenReturn(Optional.of(sell(ExecutionState.PENDING)),
                Optional.of(sell(ExecutionState.FILLED)));
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(false);

        ExecutionResult result = service().fill(ID, new BigDecimal("151"));

        assertEquals(Outcome.NOT_PENDING, result.outcome());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(store, never()).setFillQuantity(anyLong(), any());
    }
}
