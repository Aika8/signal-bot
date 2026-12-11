package io.github.signalbot.autonomous;

import io.github.signalbot.config.AlpacaProperties;
import io.github.signalbot.config.AutonomousProperties;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.config.FinnhubProperties;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.execution.ExecutionMode;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261209-12: the D-006 earnings blackout needs the Finnhub earnings calendar; without it the blackout is
 * silently skipped on every BUY, so the autonomous switch refuses to start unless Finnhub is on or the blackout is
 * explicitly set to 0.
 */
class AutonomousEarningsCalendarTest {

    @Test
    void blackoutOnWithoutFinnhubIsTheOnlyViolation() {
        String v = AutonomousMode.earningsCalendarViolation(2, false).orElseThrow();
        assertTrue(v.contains("finnhub.enabled must be true"), v);
        assertTrue(v.contains("earnings-blackout-trading-days=0"), v);
        assertEquals(Optional.empty(), AutonomousMode.earningsCalendarViolation(2, true));
        assertEquals(Optional.empty(), AutonomousMode.earningsCalendarViolation(0, false));
        assertEquals(Optional.empty(), AutonomousMode.earningsCalendarViolation(0, true));
    }

    @Test
    void switchOnWithBlackoutAndNoFinnhubFailsStartup() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                mode(true, 2, false, tradeQuery)::start);
        assertTrue(e.getMessage().contains("finnhub.enabled must be true"), e.getMessage());
        assertTrue(e.getMessage().contains("earnings-blackout-trading-days=0"), e.getMessage());
        verifyNoInteractions(tradeQuery);
    }

    @Test
    void switchOnWithFinnhubEnabledStarts() {
        TradeQueryStore tradeQuery = journal();
        mode(true, 2, true, tradeQuery).start();
        verify(tradeQuery).closedResultsR();
    }

    @Test
    void switchOnWithBlackoutOffStartsWithoutFinnhub() {
        TradeQueryStore tradeQuery = journal();
        mode(true, 0, false, tradeQuery).start();
        verify(tradeQuery).closedResultsR();
    }

    @Test
    void switchOffChecksNothing() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        mode(false, 2, false, tradeQuery).start();
        verifyNoInteractions(tradeQuery);
    }

    @Test
    void calendarViolationIsListedWithTheOtherSubFlags() {
        AutonomousMode mode = new AutonomousMode(new AutonomousProperties(true),
                new ClaudeProperties(false, "claude-opus-5-5", 2000), trigger(), execution(),
                mock(TradeQueryStore.class), alpaca(), new PortfolioProperties(PortfolioSource.PAPER, null),
                new RiskProperties(2), new FinnhubProperties(false, null, null));
        IllegalStateException e = assertThrows(IllegalStateException.class, mode::start);
        assertTrue(e.getMessage().contains("claude.enabled"), e.getMessage());
        assertTrue(e.getMessage().contains("finnhub.enabled must be true"), e.getMessage());
    }

    private static TradeQueryStore journal() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        when(tradeQuery.closedResultsR()).thenReturn(List.of());
        when(tradeQuery.closedWithoutRCount()).thenReturn(0L);
        return tradeQuery;
    }

    private static AutonomousMode mode(boolean switchOn, int blackoutDays, boolean finnhubEnabled,
                                       TradeQueryStore tradeQuery) {
        return new AutonomousMode(new AutonomousProperties(switchOn),
                new ClaudeProperties(true, "claude-opus-5-5", 2000), trigger(), execution(), tradeQuery, alpaca(),
                new PortfolioProperties(PortfolioSource.PAPER, null), new RiskProperties(blackoutDays),
                new FinnhubProperties(finnhubEnabled, null, null));
    }

    private static AlpacaProperties alpaca() {
        return new AlpacaProperties(true, null, null, null, null, null);
    }

    private static TriggerProperties trigger() {
        return new TriggerProperties(false, null, 0, 0, 0, null, null);
    }

    private static ExecutionProperties execution() {
        return new ExecutionProperties(ExecutionMode.AUTO, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000);
    }
}
