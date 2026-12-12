package io.github.signalbot.application.trigger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * SB-214: {@link ExitGuard} fixed levels at their edges — what {@code ExitGuardTest} does not cover. Uses only
 * {@code arm(…)} and {@code EXIT_STOP}/{@code EXIT_TP}.
 */
class ExitGuardEdgeTest {

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    @Test
    void priceEqualToTheStopFires() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        ExitSignal s = guard.onPrice("AAPL", bd("100")).orElseThrow();

        assertEquals("AAPL", s.symbol());
        assertEquals(ExitType.EXIT_STOP, s.type());
        assertEquals(0, s.triggerPrice().compareTo(bd("100")));
        assertEquals(0, s.level().compareTo(bd("100")));
        assertNull(s.suggestedLimit());
    }

    @Test
    void priceEqualToTheStopWithADifferentScaleFires() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        assertEquals(ExitType.EXIT_STOP, guard.onPrice("AAPL", bd("100.00")).orElseThrow().type());
    }

    @Test
    void priceJustAboveTheStopDoesNotFire() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        assertTrue(guard.onPrice("AAPL", bd("100.0001")).isEmpty());
    }

    @Test
    void priceEqualToTheTakeProfitFires() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        ExitSignal s = guard.onPrice("AAPL", bd("120")).orElseThrow();

        assertEquals(ExitType.EXIT_TP, s.type());
        assertEquals(0, s.triggerPrice().compareTo(bd("120")));
        assertEquals(0, s.level().compareTo(bd("120")));
        assertNull(s.suggestedLimit());
    }

    @Test
    void priceJustBelowTheTakeProfitDoesNotFire() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        assertTrue(guard.onPrice("AAPL", bd("119.9999")).isEmpty());
    }

    @Test
    void nullPriceNeverFiresAndLeavesTheLevelsArmed() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        assertTrue(guard.onPrice("AAPL", null).isEmpty());
        assertTrue(guard.onPrice("AAPL", null).isEmpty());

        // the null tick consumed nothing: the stop still fires afterwards
        assertEquals(ExitType.EXIT_STOP, guard.onPrice("AAPL", bd("99")).orElseThrow().type());
    }

    @Test
    void nullPriceForAnUnarmedSymbolNeverFires() {
        assertTrue(new ExitGuard().onPrice("AAPL", null).isEmpty());
    }

    @Test
    void nullStopWithATakeProfitFiresOnlyTheTakeProfit() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", null, bd("120"));

        assertTrue(guard.onPrice("AAPL", bd("1")).isEmpty());          // far below any stop: nothing
        assertTrue(guard.onPrice("AAPL", bd("0")).isEmpty());
        assertEquals(ExitType.EXIT_TP, guard.onPrice("AAPL", bd("120")).orElseThrow().type());
        assertTrue(guard.onPrice("AAPL", bd("125")).isEmpty());        // take-profit fires once
        assertTrue(guard.onPrice("AAPL", bd("1")).isEmpty());          // still no stop
    }

    @Test
    void bothLevelsNullNeverFires() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", null, null);

        assertTrue(guard.onPrice("AAPL", bd("0")).isEmpty());
        assertTrue(guard.onPrice("AAPL", bd("1000000")).isEmpty());
        assertEquals(Set.of("AAPL"), guard.armedSymbols());
    }

    /**
     * Pinned as the code does it: after the stop fired, the take-profit stays armed, so a later price at or above it
     * fires {@code EXIT_TP} too (each level fires at most once, independently). Whoever handles the stop exit is
     * expected to disarm the symbol; the guard itself does not.
     */
    @Test
    void aGuardWhoseStopFiredCanStillFireItsTakeProfitLater() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        assertEquals(ExitType.EXIT_STOP, guard.onPrice("AAPL", bd("99")).orElseThrow().type());
        assertTrue(guard.onPrice("AAPL", bd("110")).isEmpty());
        assertEquals(ExitType.EXIT_TP, guard.onPrice("AAPL", bd("120")).orElseThrow().type());

        // both fired: nothing more until re-armed
        assertTrue(guard.onPrice("AAPL", bd("90")).isEmpty());
        assertTrue(guard.onPrice("AAPL", bd("130")).isEmpty());
        assertEquals(Set.of("AAPL"), guard.armedSymbols());
    }

    @Test
    void aGuardWhoseTakeProfitFiredCanStillFireItsStopLater() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        assertEquals(ExitType.EXIT_TP, guard.onPrice("AAPL", bd("121")).orElseThrow().type());
        assertEquals(ExitType.EXIT_STOP, guard.onPrice("AAPL", bd("100")).orElseThrow().type());
    }

    @Test
    void levelsArePerSymbol() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));
        guard.arm("MSFT", bd("300"), bd("350"));

        assertEquals(ExitType.EXIT_STOP, guard.onPrice("AAPL", bd("100")).orElseThrow().type());
        // AAPL's fired stop does not touch MSFT; 100 is below MSFT's stop, so it fires for MSFT too
        ExitSignal msft = guard.onPrice("MSFT", bd("100")).orElseThrow();
        assertEquals("MSFT", msft.symbol());
        assertEquals(0, msft.level().compareTo(bd("300")));
    }

    @Test
    void armedSymbolsIsACopy() {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAPL", bd("100"), bd("120"));

        Set<String> before = guard.armedSymbols();
        guard.arm("MSFT", bd("300"), null);
        guard.disarm("AAPL");

        assertEquals(Set.of("AAPL"), before);                          // later changes do not show through
        assertEquals(Set.of("MSFT"), guard.armedSymbols());
        assertThrows(UnsupportedOperationException.class, () -> before.remove("AAPL"));
        assertThrows(UnsupportedOperationException.class, () -> before.add("TSLA"));
    }

    @Test
    void armedSymbolsIsEmptyForANewGuard() {
        assertTrue(new ExitGuard().armedSymbols().isEmpty());
        assertFalse(new ExitGuard().onPrice("AAPL", bd("1")).isPresent());
    }
}
