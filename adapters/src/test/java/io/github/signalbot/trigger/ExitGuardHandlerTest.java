package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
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
import io.github.signalbot.persistence.PositionGuardStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * SB-215: the happy and quiet paths of {@link ExitGuardHandler} for an {@code EXIT_STOP} — a symbol not held, a
 * held symbol, and no notifier bean.
 */
class ExitGuardHandlerTest {

    private final PortfolioReader portfolioReader = mock(PortfolioReader.class);
    private final ExecutionService executionService = mock(ExecutionService.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExitGuard exitGuard = new ExitGuard();

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @SuppressWarnings("unchecked")
    private ExitGuardHandler handler(Notifier available) {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(available);
        return new ExitGuardHandler(portfolioReader, provider, exitGuard, guardStore, executionService);
    }

    private ExitSignal stopAt89() {
        exitGuard.arm("AAPL", bd("90"), null);
        ExitSignal stop = exitGuard.onPrice("AAPL", bd("89")).orElseThrow();
        assertEquals(ExitType.EXIT_STOP, stop.type());
        return stop;
    }

    private void holdAapl(String quantity) {
        Position held = new Position("AAPL", null, Venue.US, bd(quantity), bd(quantity), bd("100"), bd("110"),
                Ccy.USD, bd("0"), bd("0"), bd("0"), false, false, Instant.now());
        Position other = new Position("MSFT", null, Venue.US, bd("3"), bd("3"), bd("300"), bd("310"),
                Ccy.USD, bd("0"), bd("0"), bd("0"), false, false, Instant.now());
        when(portfolioReader.read())
                .thenReturn(new Portfolio(List.of(other, held), bd("0"), Map.of(), Instant.now()));
    }

    @Test
    void stopForSymbolNotHeldOnlyDisarmsAndDeletesTheGuard() {
        ExitSignal stop = stopAt89();
        when(portfolioReader.read()).thenReturn(new Portfolio(List.of(), bd("0"), Map.of(), Instant.now()));

        handler(notifier).handle(stop);

        assertTrue(exitGuard.armedSymbols().isEmpty());
        verify(guardStore).delete("AAPL");
        verifyNoInteractions(executionService);
        verifyNoInteractions(notifier);
    }

    @Test
    void stopForHeldSymbolSubmitsOneSellOfTheWholeQuantity() {
        ExitSignal stop = stopAt89();
        holdAapl("7");

        handler(notifier).handle(stop);

        ArgumentCaptor<Verdict> sell = ArgumentCaptor.forClass(Verdict.class);
        verify(executionService).submit(sell.capture(), eq(ExecutionSource.EXIT), eq(bd("89")));
        verifyNoMoreInteractions(executionService);
        assertEquals("AAPL", sell.getValue().symbol());
        assertEquals(Action.SELL, sell.getValue().action());
        assertEquals(0, bd("7").compareTo(sell.getValue().quantity()));
        assertEquals(0, bd("89").compareTo(sell.getValue().entry()));
        verify(notifier).send(any(Verdict.class), anyString());
        verify(guardStore).delete("AAPL");
        assertTrue(exitGuard.armedSymbols().isEmpty());
    }

    @Test
    void withoutNotifierHeldStopStillSubmitsAndNothingThrows() {
        ExitSignal stop = stopAt89();
        holdAapl("7");

        assertDoesNotThrow(() -> handler(null).handle(stop));

        verify(executionService).submit(any(Verdict.class), eq(ExecutionSource.EXIT), eq(bd("89")));
        verifyNoMoreInteractions(executionService);
    }

    @Test
    void withoutNotifierStopForSymbolNotHeldDoesNotThrow() {
        ExitSignal stop = stopAt89();
        when(portfolioReader.read()).thenReturn(new Portfolio(List.of(), bd("0"), Map.of(), Instant.now()));

        assertDoesNotThrow(() -> handler(null).handle(stop));

        verifyNoInteractions(executionService);
        verify(guardStore).delete("AAPL");
    }
}
