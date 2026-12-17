package io.github.signalbot.application.risk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests added by the hand mutation run of SB-711 (report: {@code docs/backlog/reports/SB-711.md}). Each one kills a
 * mutant of {@link StopPolicy} that the earlier tests let survive.
 */
class StopPolicyMutationTest {

    @Test
    void nullEntryFailsEvenWithoutAtr() {
        // With no ATR the method returns before it touches the entry: only the up-front null check catches it.
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StopPolicy.forBuy(null, null, Optional.empty()));
        assertEquals("entry", e.getMessage());
    }

    @Test
    void nullAtrFailsNamingTheArgument() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> StopPolicy.forBuy(new BigDecimal("100"), new BigDecimal("97"), null));
        assertEquals("atr", e.getMessage());
    }
}
