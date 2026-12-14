package io.github.signalbot.execution;

import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A daily loss stop that cannot be checked at the fill refuses the BUY with a text that names only the simple
 * exception class (AUTO-20261214-13): the exception message may carry SQL or a URL and must not reach Telegram or
 * the FAILED row.
 */
class BuyFillLossStopCheckFailureTextTest {

    private static final long ID = 11L;
    private static final String SYMBOL = "AAPL";

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final PortfolioReader portfolioReader = mock(PortfolioReader.class);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        return p;
    }

    private ExecutionService service() {
        return new ExecutionService(store, paperWallet, provider((ExecutionGateway) null),
                new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000),
                new ExitGuard(), guardStore,
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                assembler, TransactionOperations.withoutTransaction(), provider((PositionStore) null),
                provider((MarketClock) null), provider(dailyPnl), provider(portfolioReader),
                new RiskLimitEvaluator(RiskLimits.defaults()));
    }

    private void pendingBuy() {
        ExecutionRow row = new ExecutionRow(ID, SYMBOL, Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("88"), null, new BigDecimal("96"), ExecutionState.PENDING,
                Instant.now().minusSeconds(60));
        when(store.find(ID)).thenReturn(Optional.of(row));
        when(store.findPending()).thenReturn(List.of(row));
        when(guardStore.findAllGuards()).thenReturn(List.of());
        when(store.markFailed(eq(ID), any(), any())).thenReturn(true);
    }

    private void assertSafeRefusal(ExecutionResult result, String simpleName) {
        String expected = "the daily loss stop could not be checked (" + simpleName
                + "); new BUYs are refused until it can be";
        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(store).markFailed(eq(ID), reason.capture(), any());
        for (String text : List.of(result.message(), reason.getValue())) {
            assertTrue(text.contains(expected), text);
            assertFalse(text.contains("secret-host"), text);
            assertFalse(text.contains("java.lang."), text);
        }
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
    }

    @Test
    void failedPortfolioReadShowsOnlyTheSimpleClassName() {
        pendingBuy();
        when(dailyPnl.realizedOn(any())).thenReturn(new BigDecimal("-31500"));
        when(portfolioReader.read()).thenThrow(new IllegalStateException("jdbc:postgresql://secret-host/db"));

        assertSafeRefusal(service().fill(ID, new BigDecimal("96")), "IllegalStateException");
    }

    @Test
    void failedRealizedPnlReadShowsOnlyTheSimpleClassName() {
        pendingBuy();
        when(dailyPnl.realizedOn(any())).thenThrow(
                new IllegalArgumentException("bad SQL grammar [select * from daily_pnl] at secret-host"));

        assertSafeRefusal(service().fill(ID, new BigDecimal("96")), "IllegalArgumentException");
    }
}
