package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests added by the hand mutation run of SB-714 (report: {@code docs/backlog/reports/SB-714.md}). Each one kills a
 * mutant of {@link ExitGuard} that the earlier tests let survive.
 */
class ExitGuardMutationTest {

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    @Test
    void armTrailingRejectsNullLevelsAndArmsNothing() {
        ExitGuard guard = new ExitGuard();
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> guard.armTrailing("AAPL", bd("96"), null));
        assertEquals("trailing", e.getMessage());
        assertTrue(guard.armedSymbols().isEmpty());
    }

    @Test
    void restoreRejectsNullLevelsAndArmsNothing() {
        ExitGuard guard = new ExitGuard();
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> guard.restore("AAPL", bd("96"), null, bd("112"), true));
        assertEquals("trailing", e.getMessage());
        assertTrue(guard.armedSymbols().isEmpty());
    }

    @Test
    void restoredGuardKeepsItsStop() {
        ExitGuard guard = new ExitGuard();
        guard.restore("AAPL", bd("96"), new TrailingLevels(bd("108"), bd("2"), bd("0.2")), null, false);

        ExitSignal s = guard.onPrice("AAPL", bd("95")).orElseThrow();
        assertEquals(ExitType.EXIT_STOP, s.type());
        assertEquals(bd("96"), s.level());
    }

    @Test
    void snapshotOfAFixedGuardIsEmpty() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("96"), bd("110"));
        assertEquals(Optional.empty(), guard.snapshot("AAPL"));
    }

    @Test
    void anEqualPriceAfterActivationLeavesTheBestAsItWas() {
        ExitGuard guard = new ExitGuard();
        guard.armTrailing("AAPL", bd("96"), new TrailingLevels(bd("108"), bd("2"), bd("0.2")));
        guard.onPrice("AAPL", bd("110"));                              // activates, best 110

        assertTrue(guard.onPrice("AAPL", bd("110.00")).isEmpty());    // same value, other scale: not a new best
        assertEquals(new TrailingState(bd("110"), true), guard.state("AAPL").orElseThrow());
    }

    @Test
    void aFiredStopKeepsAFiredTakeProfitFired() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("90"), bd("110"));
        assertEquals(ExitType.EXIT_TP, guard.onPrice("AAPL", bd("110")).orElseThrow().type());
        assertEquals(ExitType.EXIT_STOP, guard.onPrice("AAPL", bd("90")).orElseThrow().type());

        assertTrue(guard.onPrice("AAPL", bd("111")).isEmpty());      // each level fires at most once
    }

    @Test
    void activationAfterAFiredStopDoesNotReArmTheStop() {
        ExitGuard guard = new ExitGuard();
        // Offset 20: after activation at 111 the trailing exit level is 91, so 95 is above it.
        guard.armTrailing("AAPL", bd("96"), new TrailingLevels(bd("110"), bd("20"), bd("0.2")));
        assertEquals(ExitType.EXIT_STOP, guard.onPrice("AAPL", bd("95")).orElseThrow().type());
        assertTrue(guard.onPrice("AAPL", bd("111")).isEmpty());       // activates trailing

        assertTrue(guard.onPrice("AAPL", bd("95")).isEmpty());        // the stop already fired once
    }
}
