package io.github.signalbot.application.trigger;

import io.github.signalbot.application.risk.StopDecision;
import io.github.signalbot.application.risk.StopPolicy;
import io.github.signalbot.application.risk.StopSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D-004 with D-002 (AUTO-20261201-9): the lowest price at which the trailing exit can fire after activation is
 * {@code activation − offset} = {@code entry + 2R − 1 ATR}. Over the whole accepted stop band (R from 1.5 to 3 ATR)
 * that floor stays above the stop, and in R it is exactly {@code 2 − ATR/R}: 1.5R only for the ATR stop (R = 2 ATR),
 * ≈ 1.33R for Claude's stop at 1.5 ATR. The stops come from {@link StopPolicy#forBuy}, the levels from
 * {@link TrailingPolicy#forFill}, so the test follows the policies rather than copied constants.
 */
class TrailingFloorTest {

    private static final BigDecimal ENTRY = new BigDecimal("100");
    private static final BigDecimal ATR = new BigDecimal("2");
    private static final BigDecimal TOLERANCE = new BigDecimal("1e-9");
    private static final MathContext MC = MathContext.DECIMAL128;

    @ParameterizedTest(name = "stop at {0} ATR ({1}) → floor {2}R")
    @CsvSource({
            // distance in ATR, expected stop source, expected floor in R (2 − 1/distance)
            "1.5, CLAUDE, 1.333333333333333333",
            "2,   CLAUDE, 1.5",
            "2.5, CLAUDE, 1.6",
            "3,   CLAUDE, 1.666666666666666667",
    })
    void claudeStopInsideTheBandKeepsTheFloorAboveTheStop(String distanceAtr, StopSource source, String expectedR) {
        BigDecimal claudeStop = ENTRY.subtract(new BigDecimal(distanceAtr).multiply(ATR));
        assertFloor(claudeStop, source, new BigDecimal(expectedR));
    }

    @Test
    void atrStopGivesExactlyOneAndAHalfR() {
        // no Claude stop → StopPolicy replaces it with entry − K × ATR
        assertFloor(null, StopSource.ATR, new BigDecimal("1.5"));
    }

    private static void assertFloor(BigDecimal claudeStop, StopSource expectedSource, BigDecimal expectedR) {
        StopDecision decision = StopPolicy.forBuy(ENTRY, claudeStop, Optional.of(ATR)).orElseThrow();
        assertEquals(expectedSource, decision.source());
        BigDecimal stop = decision.stop();

        TrailingLevels levels = TrailingPolicy.forFill(ENTRY, stop, ATR).orElseThrow();
        BigDecimal floor = levels.activation().subtract(levels.offset());

        assertTrue(floor.compareTo(stop) > 0, () -> "trailing floor " + floor + " is not above the stop " + stop);

        BigDecimal r = ENTRY.subtract(stop);
        BigDecimal floorInR = floor.subtract(ENTRY).divide(r, MC);
        assertWithin(expectedR, floorInR, "floor in R");

        BigDecimal formula = new BigDecimal("2").subtract(ATR.divide(r, MC));
        assertWithin(formula, floorInR, "2 − ATR/R");
    }

    private static void assertWithin(BigDecimal expected, BigDecimal actual, String what) {
        assertTrue(expected.subtract(actual).abs().compareTo(TOLERANCE) <= 0,
                () -> what + ": expected " + expected + " but was " + actual);
    }
}
