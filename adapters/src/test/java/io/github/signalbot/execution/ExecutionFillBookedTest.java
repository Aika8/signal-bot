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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** AUTO-20261204-1: the reply to Executed says what the paper wallet booked. */
class ExecutionFillBookedTest {

    private static final FeeBreakdown FEE = new FeeBreakdown(new BigDecimal("26.25"), new BigDecimal("525"),
            BigDecimal.ZERO, new BigDecimal("551.25"), "us-per-share");

    private static PaperFill fill(Action action, String qty, String price, String gain, String tax) {
        return new PaperFill("AAPL", action, new BigDecimal(qty), new BigDecimal(price), FEE,
                new BigDecimal(gain), new BigDecimal(tax), Instant.parse("2026-12-04T15:00:00Z"));
    }

    private static ExecutionResult filled(PaperFill fill, String asked, String price) {
        return new ExecutionResult(1L, Outcome.FILLED, ExecutionState.FILLED, new BigDecimal(price), null, null,
                fill, asked == null ? null : new BigDecimal(asked));
    }

    @Test
    void buyFillSaysWhatWasBookedAndTheFee() {
        ExecutionResult result = filled(fill(Action.BUY, "10", "190", "0", "0"), "10", "190");

        assertEquals("Filled at 190.\nBooked: BUY AAPL x10, fee 551.25 KZT.", result.operatorMessage());
        assertEquals("Filled at 190.", result.message());
    }

    @Test
    void cappedGainingSellShowsAskedQuantityGainAndAccruedTax() {
        ExecutionResult result = filled(fill(Action.SELL, "5.000", "200", "52500", "5250"), "7", "200");

        assertEquals("Filled at 200.\nBooked: SELL AAPL x5 (asked 7), fee 551.25 KZT.\n"
                + "Realized 52500.00 KZT before fees; tax 5250.00 KZT accrued, not taken from cash.",
                result.operatorMessage());
    }

    @Test
    void losingSellSaysNoTax() {
        ExecutionResult result = filled(fill(Action.SELL, "5", "180", "-10500", "0"), "5", "180");

        assertEquals("Filled at 180.\nBooked: SELL AAPL x5, fee 551.25 KZT.\n"
                + "Realized -10500.00 KZT before fees; no tax.", result.operatorMessage());
    }

    @Test
    void askedQuantityEqualInValueIsNotShown() {
        ExecutionResult result = filled(fill(Action.BUY, "10", "190", "0", "0"), "10.00", "190");

        assertEquals("Filled at 190.\nBooked: BUY AAPL x10, fee 551.25 KZT.", result.operatorMessage());
    }

    @Test
    void filledWithoutPaperFillAndOtherOutcomesKeepMessage() {
        ExecutionResult[] results = {
                new ExecutionResult(1L, Outcome.FILLED, ExecutionState.FILLED, new BigDecimal("151"), null),
                new ExecutionResult(1L, Outcome.SKIPPED, ExecutionState.SKIPPED, null, null, "Exit kept."),
                new ExecutionResult(1L, Outcome.NOT_PENDING, ExecutionState.FILLED, null, null),
                new ExecutionResult(1L, Outcome.NOT_FOUND, null, null, null),
                new ExecutionResult(1L, Outcome.NO_PRICE, ExecutionState.PENDING, null, null),
                new ExecutionResult(1L, Outcome.FAILED, ExecutionState.FAILED, null, "No position to sell"),
                new ExecutionResult(1L, Outcome.FAILED, ExecutionState.FAILED, null, "x", null,
                        fill(Action.BUY, "10", "190", "0", "0"), new BigDecimal("10")),
        };
        for (ExecutionResult result : results) {
            assertEquals(result.message(), result.operatorMessage());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void serviceFillCarriesTheBookedPaperFill() {
        ExecutionStore store = mock(ExecutionStore.class);
        PaperWallet wallet = mock(PaperWallet.class);
        ObjectProvider<ExecutionGateway> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(ExecutionGateway.class));
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        ExecutionService service = new ExecutionService(store, wallet, provider, props, new ExitGuard(),
                mock(PositionGuardStore.class),
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction());
        ExecutionRow row = new ExecutionRow(1L, "AAPL", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), ExecutionState.PENDING,
                Instant.now().minusSeconds(10));
        when(store.find(1L)).thenReturn(Optional.of(row));
        when(store.markFilled(eq(1L), any(), any(), any(), anyLong())).thenReturn(true);
        when(wallet.applyAt(any(), any(), any())).thenReturn(fill(Action.BUY, "2", "151", "0", "0"));

        ExecutionResult result = service.fill(1L, new BigDecimal("151"));

        assertEquals(Outcome.FILLED, result.outcome());
        assertEquals("Filled at 151.", result.message());
        assertTrue(result.operatorMessage().contains("Booked:"), result.operatorMessage());
        assertEquals("Filled at 151.\nBooked: BUY AAPL x2, fee 551.25 KZT.", result.operatorMessage());
    }
}
