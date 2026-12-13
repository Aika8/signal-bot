package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.PositionGuardStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261212-12: when the SELL prompt cannot follow a fired exit alert, a second alert says so and that the
 * (already deleted) stop guard will not fire again.
 */
class ExitAlertNoPromptTest {

    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final PortfolioReader portfolioReader = mock(PortfolioReader.class);
    private final ExecutionService executionService = mock(ExecutionService.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExitGuard exitGuard = new ExitGuard();

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @SuppressWarnings("unchecked")
    private ExitGuardHandler handler() {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notifier);
        return new ExitGuardHandler(portfolioReader, provider, exitGuard, guardStore, executionService);
    }

    private ExitSignal stopAt89() {
        exitGuard.armTrailing("AAPL", bd("90"), new TrailingLevels(bd("100"), bd("5"), bd("0.2")));
        ExitSignal stop = exitGuard.onPrice("AAPL", bd("89")).orElseThrow();
        assertEquals(ExitType.EXIT_STOP, stop.type());
        return stop;
    }

    private void holdSevenAapl() {
        Position p = new Position("AAPL", null, Venue.US, bd("7"), bd("7"), bd("100"), bd("110"),
                Ccy.USD, bd("0"), bd("0"), bd("0"), false, false, Instant.now());
        when(portfolioReader.read()).thenReturn(new Portfolio(List.of(p), bd("0"), Map.of(), Instant.now()));
    }

    @Test
    void failedPortfolioReadAlertsThatNoPromptFollows() {
        ExitSignal stop = stopAt89();
        when(portfolioReader.read()).thenThrow(new IllegalStateException("broker down"));

        handler().handle(stop);

        verify(notifier).send(any(Verdict.class), anyString());
        verify(notifier).alert("AAPL", "no SELL prompt follows: the portfolio could not be read (broker down)."
                + " The stop guard for AAPL is removed and will not fire again; sell by hand if you hold it.");
    }

    @Test
    void failedSubmitAlertsThatNoPromptFollowsAndRethrows() {
        ExitSignal stop = stopAt89();
        holdSevenAapl();
        IllegalStateException dbDown = new IllegalStateException("db down");
        doThrow(dbDown).when(executionService).submit(any(), any(), any());

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> handler().handle(stop));

        assertSame(dbDown, thrown);
        verify(notifier).alert("AAPL", "no SELL prompt follows: the SELL could not be created (db down)."
                + " The stop guard for AAPL is removed and will not fire again; sell by hand if you hold it.");
    }

    @Test
    void exceptionWithoutMessageUsesItsClassName() {
        ExitSignal stop = stopAt89();
        when(portfolioReader.read()).thenThrow(new IllegalStateException());

        handler().handle(stop);

        verify(notifier).alert("AAPL", "no SELL prompt follows: the portfolio could not be read"
                + " (IllegalStateException). The stop guard for AAPL is removed and will not fire again;"
                + " sell by hand if you hold it.");
    }

    @Test
    void normalExitSendsNoAlert() {
        ExitSignal stop = stopAt89();
        holdSevenAapl();

        handler().handle(stop);

        verify(executionService).submit(any(), any(), any());
        verify(notifier).send(any(Verdict.class), anyString());
        verify(notifier, never()).alert(anyString(), anyString());
    }
}
