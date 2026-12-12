package io.github.signalbot.execution;

import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A BUY confirmed after today's realized loss reached the daily loss stop is refused at the fill (AUTO-20261212-6),
 * by operator reply and AUTO alike. Above the stop, or on a day without a loss, it fills as before; SELLs are never
 * checked; a service built with the older constructors does not check.
 */
class BuyFillDailyLossStopTest {

    private static final long ID = 7L;
    private static final String SYMBOL = "AAPL";
    private static final BigDecimal TOTAL = new BigDecimal("1000000");

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final PortfolioReader portfolioReader = mock(PortfolioReader.class);
    private final ExitGuard exitGuard = new ExitGuard();

    private static ExecutionProperties props() {
        return new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000);
    }

    private static TriggerEvaluator trigger() {
        return new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        return p;
    }

    private ExecutionService service() {
        return new ExecutionService(store, paperWallet, provider((ExecutionGateway) null), props(), exitGuard,
                guardStore, trigger(), assembler, TransactionOperations.withoutTransaction(),
                provider((PositionStore) null), provider((MarketClock) null), provider(dailyPnl),
                provider(portfolioReader), new RiskLimitEvaluator(RiskLimits.defaults()));
    }

    private ExecutionService legacyService() {
        return new ExecutionService(store, paperWallet, provider((ExecutionGateway) null), props(), exitGuard,
                guardStore, trigger(), assembler, TransactionOperations.withoutTransaction(),
                provider((PositionStore) null), provider((MarketClock) null));
    }

    private void pendingRow(Action action) {
        BigDecimal stop = action == Action.BUY ? new BigDecimal("88") : null;
        ExecutionRow row = new ExecutionRow(ID, SYMBOL, action, ExecutionSource.VERDICT, new BigDecimal("2"), stop,
                null, new BigDecimal("96"), ExecutionState.PENDING, Instant.now().minusSeconds(60));
        when(store.find(ID)).thenReturn(Optional.of(row));
        when(store.findPending()).thenReturn(List.of(row));
        when(guardStore.findAllGuards()).thenReturn(List.of());
        when(store.markFailed(eq(ID), any(), any())).thenReturn(true);
        FeeBreakdown fee = new FeeBreakdown(new BigDecimal("1"), new BigDecimal("190"), BigDecimal.ZERO,
                new BigDecimal("191"), "us-per-share");
        when(store.markFilled(eq(ID), any(), any(), any(), anyLong())).thenReturn(true);
        when(paperWallet.applyAt(any(), any(), eq(ID))).thenReturn(new PaperFill(SYMBOL, action,
                new BigDecimal("2"), new BigDecimal("96"), fee, BigDecimal.ZERO, BigDecimal.ZERO, Instant.now()));
    }

    private void realizedToday(String kzt) {
        when(dailyPnl.realizedOn(any())).thenReturn(new BigDecimal(kzt));
        when(portfolioReader.read()).thenReturn(new Portfolio(List.of(), TOTAL, Map.of(), Instant.now()));
    }

    private void assertRefused(ExecutionResult result, String reasonPart) {
        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals(ExecutionState.FAILED, result.state());
        assertTrue(result.message().contains(reasonPart), result.message());
        verify(store).markFailed(eq(ID), argThat(r -> r.contains(reasonPart)), any());
        verify(store, never()).markFilled(anyLong(), any(), any(), any(), anyLong());
        verify(paperWallet, never()).applyAt(any(), any(), any());
        verify(guardStore, never()).upsert(any(), any(), any());
        verify(guardStore, never()).saveTrailing(any(), any(), any());
        assertTrue(exitGuard.armedSymbols().isEmpty(), "no guard armed");
    }

    private void assertFilled(ExecutionResult result) {
        assertEquals(Outcome.FILLED, result.outcome());
        verify(paperWallet).applyAt(any(), any(), eq(ID));
        verify(store, never()).markFailed(anyLong(), any(), any());
    }

    @Test
    void operatorFillAfterTheStopWasHitIsRefused() {
        pendingRow(Action.BUY);
        realizedToday("-31500");

        assertRefused(service().fill(ID, new BigDecimal("96")), "daily loss stop");
    }

    @Test
    void autoFillAtTheLastPriceAfterTheStopWasHitIsRefused() {
        pendingRow(Action.BUY);
        realizedToday("-31500");
        when(assembler.snapshot(SYMBOL)).thenReturn(
                new PriceSnapshot(SYMBOL, new BigDecimal("96"), new BigDecimal("96.1"), Instant.now()));

        assertRefused(service().fillAtLastPrice(ID), "daily loss stop");
    }

    @Test
    void lossAboveTheStopFillsAsBefore() {
        pendingRow(Action.BUY);
        realizedToday("-29000");

        assertFilled(service().fill(ID, new BigDecimal("96")));
        assertTrue(exitGuard.armedSymbols().contains(SYMBOL));
    }

    @Test
    void dayWithoutALossFillsWithoutReadingThePortfolio() {
        pendingRow(Action.BUY);
        when(dailyPnl.realizedOn(any())).thenReturn(new BigDecimal("1200"));

        assertFilled(service().fill(ID, new BigDecimal("96")));
        verifyNoInteractions(portfolioReader);
    }

    @Test
    void flatDayFillsWithoutReadingThePortfolio() {
        pendingRow(Action.BUY);
        when(dailyPnl.realizedOn(any())).thenReturn(BigDecimal.ZERO);

        assertFilled(service().fill(ID, new BigDecimal("96")));
        verifyNoInteractions(portfolioReader);
    }

    @Test
    void sellIsNeverChecked() {
        pendingRow(Action.SELL);
        realizedToday("-50000");

        assertFilled(service().fill(ID, new BigDecimal("96")));
        verifyNoInteractions(dailyPnl, portfolioReader);
    }

    @Test
    void failedPortfolioReadOnALossDayRefusesTheBuy() {
        pendingRow(Action.BUY);
        when(dailyPnl.realizedOn(any())).thenReturn(new BigDecimal("-31500"));
        when(portfolioReader.read()).thenThrow(new IllegalStateException("portfolio unavailable"));

        assertRefused(service().fill(ID, new BigDecimal("96")), "daily loss stop could not be checked");
    }

    @Test
    void serviceBuiltWithTheOlderConstructorDoesNotCheck() {
        pendingRow(Action.BUY);
        realizedToday("-31500");

        assertFilled(legacyService().fill(ID, new BigDecimal("96")));
        verifyNoInteractions(dailyPnl, portfolioReader);
    }
}
