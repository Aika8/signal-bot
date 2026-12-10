package io.github.signalbot.autonomous;

import io.github.signalbot.config.AlpacaProperties;
import io.github.signalbot.config.AutonomousProperties;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.execution.ExecutionMode;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261205-15 (D-011, fail fast, never half-on): the autonomous switch also needs the Alpaca market-data feed.
 * Without it there are no prices — no price triggers, no exits, no fills — while news and earnings triggers would
 * still spend Claude calls.
 */
class AutonomousFeedTest {

    private static final String ALPACA = "alpaca.enabled must be true";

    @Test
    void switchOnWithEverythingElseWiredButAlpacaOffFailsStartup() {
        AutonomousMode mode = mode(true, false, null);
        IllegalStateException e = assertThrows(IllegalStateException.class, mode::start);
        assertTrue(e.getMessage().contains(ALPACA), e.getMessage());
        assertTrue(!e.getMessage().contains("claude.enabled"), e.getMessage());
        assertTrue(!e.getMessage().contains("dry-run"), e.getMessage());
        assertTrue(!e.getMessage().contains("execution.mode"), e.getMessage());
    }

    @Test
    void switchOnWithAlpacaEnabledStarts() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        when(tradeQuery.closedResultsR()).thenReturn(List.of());
        when(tradeQuery.closedWithoutRCount()).thenReturn(0L);
        mode(true, true, tradeQuery).start();
    }

    @Test
    void switchOffNeverChecksAlpaca() {
        mode(false, false, null).start();
    }

    @Test
    void fourArgumentViolationsAddsTheFeedCheckOnly() {
        assertEquals(List.of(), AutonomousMode.violations(true, false, true, true));
        assertEquals(List.of("alpaca.enabled must be true (no prices: no triggers, no exits, no fills otherwise)"),
                AutonomousMode.violations(true, false, true, false));
        assertEquals(4, AutonomousMode.violations(false, true, false, false).size());
        assertEquals(AutonomousMode.violations(false, true, false),
                AutonomousMode.violations(false, true, false, true));
    }

    @Test
    void threeArgumentViolationsIsUnchanged() {
        assertEquals(List.of(), AutonomousMode.violations(true, false, true));
        assertEquals(3, AutonomousMode.violations(false, true, false).size());
        assertTrue(AutonomousMode.violations(false, true, false).stream().noneMatch(v -> v.contains("alpaca")));
    }

    @Test
    void fiveArgumentConstructorDoesNotCheckTheFeed() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        when(tradeQuery.closedResultsR()).thenReturn(List.of());
        when(tradeQuery.closedWithoutRCount()).thenReturn(0L);
        new AutonomousMode(new AutonomousProperties(true), claude(), trigger(), execution(), tradeQuery).start();
    }

    private static AutonomousMode mode(boolean switchOn, boolean alpacaEnabled, TradeQueryStore tradeQuery) {
        return new AutonomousMode(new AutonomousProperties(switchOn), claude(), trigger(), execution(), tradeQuery,
                new AlpacaProperties(alpacaEnabled, null, null, null, null, null));
    }

    private static ClaudeProperties claude() {
        return new ClaudeProperties(true, "claude-opus-5-5", 2000);
    }

    private static TriggerProperties trigger() {
        return new TriggerProperties(false, null, 0, 0, 0, null, null);
    }

    private static ExecutionProperties execution() {
        return new ExecutionProperties(ExecutionMode.AUTO, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000);
    }
}
