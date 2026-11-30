package io.github.signalbot.autonomous;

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
 * D-011: the single autonomous switch is coherent or the context fails. The switch is on only when Claude is
 * enabled, dry-run is off and execution is AUTO; any other combination with the switch on is a half-on loop that
 * would silently stop trading, so startup fails with a message naming exactly what to set.
 */
class AutonomousModeTest {

    @Test
    void noViolationsWhenFullyWired() {
        assertEquals(List.of(), AutonomousMode.violations(true, false, true));
    }

    @Test
    void eachSubFlagIsReportedOnItsOwn() {
        assertEquals(1, AutonomousMode.violations(false, false, true).size(), "claude disabled");
        assertTrue(AutonomousMode.violations(false, false, true).get(0).contains("claude.enabled"));

        assertEquals(1, AutonomousMode.violations(true, true, true).size(), "dry-run on");
        assertTrue(AutonomousMode.violations(true, true, true).get(0).contains("dry-run"));

        assertEquals(1, AutonomousMode.violations(true, false, false).size(), "execution not AUTO");
        assertTrue(AutonomousMode.violations(true, false, false).get(0).contains("execution.mode"));
    }

    @Test
    void allThreeViolationsListedTogether() {
        assertEquals(3, AutonomousMode.violations(false, true, false).size());
    }

    @Test
    void disabledSwitchNeverThrowsAndNeverReadsTheJournal() {
        // tradeQuery is never touched when the switch is off: a null here must not matter.
        AutonomousMode mode = new AutonomousMode(enabled(false), claude(true), trigger(false), execution(ExecutionMode.AUTO), null);
        mode.start();
    }

    @Test
    void enabledButHalfOnFailsStartupWithWhatToSet() {
        AutonomousMode mode = new AutonomousMode(enabled(true), claude(false), trigger(true), execution(ExecutionMode.MANUAL), null);
        IllegalStateException e = assertThrows(IllegalStateException.class, mode::start);
        assertTrue(e.getMessage().contains("claude.enabled"), e.getMessage());
        assertTrue(e.getMessage().contains("dry-run"), e.getMessage());
        assertTrue(e.getMessage().contains("execution.mode"), e.getMessage());
    }

    @Test
    void enabledAndCoherentStartsAndReadsTheJournal() {
        TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
        when(tradeQuery.closedResultsR()).thenReturn(List.of());
        when(tradeQuery.closedWithoutRCount()).thenReturn(0L);
        AutonomousMode mode = new AutonomousMode(enabled(true), claude(true), trigger(false), execution(ExecutionMode.AUTO), tradeQuery);
        mode.start();
    }

    private static AutonomousProperties enabled(boolean on) {
        return new AutonomousProperties(on, "0 0 */6 * * *");
    }

    private static ClaudeProperties claude(boolean enabled) {
        return new ClaudeProperties(enabled, "claude-opus-5-5", 2000);
    }

    private static TriggerProperties trigger(boolean dryRun) {
        return new TriggerProperties(dryRun, null, 0, 0, 0, null, null);
    }

    private static ExecutionProperties execution(ExecutionMode mode) {
        return new ExecutionProperties(mode, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000);
    }
}
