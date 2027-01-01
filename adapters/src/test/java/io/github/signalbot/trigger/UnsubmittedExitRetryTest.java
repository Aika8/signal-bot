package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-013: a fired exit whose SELL could not be submitted is retried on the guard tick, never lost after one alert. */
class UnsubmittedExitRetryTest {

    private static final Instant START = Instant.parse("2026-12-28T16:00:00Z");

    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final PortfolioReader portfolio = mock(PortfolioReader.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final Notifier notifier = mock(Notifier.class);
    private final Clock clock = mock(Clock.class);
    private final ExitGuard exitGuard = new ExitGuard();
    private ExitGuardHandler handler;
    private ExitSignal stop;

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void wire() {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notifier);
        when(clock.instant()).thenReturn(START);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        handler = new ExitGuardHandler(portfolio, provider, exitGuard, guardStore, executions, clock);
        exitGuard.arm("AAPL", bd("90"), null);
        stop = exitGuard.onPrice("AAPL", bd("89")).orElseThrow();
    }

    private void held(String quantity) {
        Position p = new Position("AAPL", null, Venue.US, bd(quantity), bd(quantity), bd("100"), bd("89"),
                Ccy.USD, bd("0"), bd("0"), bd("0"), false, false, START);
        reset(portfolio);
        when(portfolio.read()).thenReturn(new Portfolio(List.of(p), bd("0"), Map.of(), START));
    }

    private void fireWithPortfolioDown() {
        when(portfolio.read()).thenThrow(new IllegalStateException("no price for MSFT"));
        handler.handle(stop);
        verify(executions, never()).submit(any(), any(), any());
    }

    @Test
    void theSellIsSubmittedOnceThePortfolioReadsAgain() {
        fireWithPortfolioDown();
        handler.onTick();
        held("7");

        handler.onTick();
        handler.onTick();

        ArgumentCaptor<Verdict> sell = ArgumentCaptor.forClass(Verdict.class);
        verify(executions, times(1)).submit(sell.capture(), eq(ExecutionSource.EXIT), eq(bd("89")));
        assertEquals(Action.SELL, sell.getValue().action());
        assertEquals(bd("7"), sell.getValue().quantity());
    }

    @Test
    void aFailedInsertIsRetriedToo() {
        held("7");
        doThrow(new IllegalStateException("db down")).when(executions).submit(any(), any(), any());
        assertThrows(IllegalStateException.class, () -> handler.handle(stop));
        reset(executions);

        handler.onTick();

        verify(executions).submit(any(), eq(ExecutionSource.EXIT), eq(bd("89")));
    }

    @Test
    void theOperatorIsAlertedAgainEveryTenMinutesWhileItFails() {
        fireWithPortfolioDown();
        when(clock.instant()).thenReturn(START.plusSeconds(599));
        handler.onTick();
        verify(notifier, never()).alert(eq("AAPL"), contains("retrying"));

        when(clock.instant()).thenReturn(START.plusSeconds(600));
        handler.onTick();
        handler.onTick();

        verify(notifier, times(1)).alert(eq("AAPL"), contains("retrying"));
    }

    @Test
    void nothingIsSubmittedWhenAnExitIsAlreadyPending() {
        fireWithPortfolioDown();
        held("7");
        when(executions.pending()).thenReturn(List.of(new ExecutionRow(3L, "AAPL", Action.SELL, ExecutionSource.EXIT,
                bd("7"), null, null, bd("89"), ExecutionState.PENDING, START)));

        handler.onTick();

        verify(executions, never()).submit(any(), any(), any());
    }

    @Test
    void aNewerGuardReplacesTheLostExit() {
        fireWithPortfolioDown();
        held("7");
        exitGuard.arm("AAPL", bd("80"), null);

        handler.onTick();

        verify(executions, never()).submit(any(), any(), any());
    }
}
