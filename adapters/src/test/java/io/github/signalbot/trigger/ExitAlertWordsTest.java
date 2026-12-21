package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO-20261205-2: the exit alert's rationale says in words which rule fired and which level was hit. */
class ExitAlertWordsTest {

    private static final String PROMPT_FOLLOWS = " A rule of the bot, not a Claude verdict; a SELL prompt follows.";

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

    private void holdAapl() {
        Position p = new Position("AAPL", null, Venue.US, bd("7"), bd("7"), bd("100"), bd("110"),
                Ccy.USD, bd("0"), bd("0"), bd("0"), false, false, Instant.now());
        when(portfolioReader.read()).thenReturn(new Portfolio(List.of(p), bd("0"), Map.of(), Instant.now()));
    }

    private Verdict alertFor(ExitSignal signal) {
        handler().handle(signal);
        ArgumentCaptor<Verdict> alert = ArgumentCaptor.forClass(Verdict.class);
        verify(notifier).send(alert.capture(), eq(expectedSummary(signal)));
        return alert.getValue();
    }

    private static String expectedSummary(ExitSignal s) {
        return "SELL AAPL now — " + s.type() + " hit at " + s.triggerPrice()
                + (s.suggestedLimit() == null ? "" : ", limit " + s.suggestedLimit());
    }

    @Test
    void stopLossNamesTheStopLevel() {
        holdAapl();
        Verdict alert = alertFor(new ExitSignal("AAPL", ExitType.EXIT_STOP, bd("89"), bd("90")));

        assertEquals("Stop-loss: the price 89 is at or below the stop 90." + PROMPT_FOLLOWS, alert.rationale());
    }

    @Test
    void trailingTakeProfitNamesTheTrailingLevel() {
        holdAapl();
        Verdict alert = alertFor(new ExitSignal("AAPL", ExitType.EXIT_TRAIL, bd("110"), bd("108.50"), bd("109.8")));

        assertEquals("Trailing take-profit: the price 110 fell to or below the trailing level 108.5 after activation."
                + PROMPT_FOLLOWS, alert.rationale());
    }

    @Test
    void fixedTakeProfitNamesItsLevel() {
        holdAapl();
        Verdict alert = alertFor(new ExitSignal("AAPL", ExitType.EXIT_TP, bd("120"), bd("118")));

        assertEquals("Take-profit: the price 120 is at or above 118." + PROMPT_FOLLOWS, alert.rationale());
    }

    @Test
    void failedPortfolioReadSaysNoPromptFollows() {
        when(portfolioReader.read()).thenThrow(new IllegalStateException("broker down"));
        ExitSignal stop = new ExitSignal("AAPL", ExitType.EXIT_STOP, bd("89"), bd("90"));

        handler().handle(stop);

        ArgumentCaptor<Verdict> alert = ArgumentCaptor.forClass(Verdict.class);
        verify(notifier).send(alert.capture(), eq("SELL AAPL now — EXIT_STOP hit at 89 (position not checked)"));
        assertEquals("Stop-loss: the price 89 is at or below the stop 90."
                + " A rule of the bot, not a Claude verdict; position not checked, no SELL prompt.",
                alert.getValue().rationale());
    }
}
