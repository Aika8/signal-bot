package io.github.signalbot.autonomous;

import io.github.signalbot.config.AlpacaProperties;
import io.github.signalbot.config.AutonomousProperties;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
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
 * AUTO-20261206-11: every AUTO fill books the paper wallet, but exits and sizing read the portfolio source, so the
 * autonomous switch refuses to start unless {@code portfolio.source} is paper.
 */
class AutonomousPortfolioSourceTest {

    @Test
    void fileAndPrivateAreViolationsPaperAndUnsetAreNot() {
        assertTrue(AutonomousMode.portfolioViolation(PortfolioSource.FILE).orElseThrow()
                .contains("portfolio.source must be paper"));
        assertTrue(AutonomousMode.portfolioViolation(PortfolioSource.PRIVATE).orElseThrow()
                .contains("portfolio.source must be paper"));
        assertEquals(Optional.empty(), AutonomousMode.portfolioViolation(PortfolioSource.PAPER));
        assertEquals(Optional.empty(), AutonomousMode.portfolioViolation(null));
    }

    @Test
    void switchOnWithFileSourceFailsStartup() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                mode(true, PortfolioSource.FILE, tradeQuery)::start);
        assertTrue(e.getMessage().contains("portfolio.source must be paper"), e.getMessage());
        verifyNoInteractions(tradeQuery);
    }

    @Test
    void switchOnWithPrivateSourceFailsStartup() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                mode(true, PortfolioSource.PRIVATE, mock(TradeQueryStore.class))::start);
        assertTrue(e.getMessage().contains("portfolio.source must be paper"), e.getMessage());
    }

    @Test
    void sourceViolationIsListedWithTheOtherSubFlags() {
        AutonomousMode mode = new AutonomousMode(new AutonomousProperties(true),
                new ClaudeProperties(false, "claude-opus-5-5", 2000), trigger(), execution(),
                mock(TradeQueryStore.class), alpaca(), new PortfolioProperties(PortfolioSource.FILE, null));
        IllegalStateException e = assertThrows(IllegalStateException.class, mode::start);
        assertTrue(e.getMessage().contains("claude.enabled"), e.getMessage());
        assertTrue(e.getMessage().contains("portfolio.source must be paper"), e.getMessage());
    }

    @Test
    void switchOnWithPaperSourceStartsAndReadsTheJournal() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        when(tradeQuery.closedResultsR()).thenReturn(List.of());
        when(tradeQuery.closedWithoutRCount()).thenReturn(0L);
        mode(true, PortfolioSource.PAPER, tradeQuery).start();
        verify(tradeQuery).closedResultsR();
    }

    @Test
    void switchOffWithFileSourceNeverThrows() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        mode(false, PortfolioSource.FILE, tradeQuery).start();
        verifyNoInteractions(tradeQuery);
    }

    private static AutonomousMode mode(boolean switchOn, PortfolioSource source, TradeQueryStore tradeQuery) {
        return new AutonomousMode(new AutonomousProperties(switchOn), new ClaudeProperties(true, "claude-opus-5-5", 2000),
                trigger(), execution(), tradeQuery, alpaca(), new PortfolioProperties(source, null));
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
