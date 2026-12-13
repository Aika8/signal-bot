package io.github.signalbot.application.review;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Definition cases for {@link RMultiple#of}: {@code R = netResultKzt / riskKzt}, scale 4, HALF_UP; losses are
 * not clipped; no usable 1R gives empty (SB-015, D-003). Values below are computed by hand.
 */
class RMultipleCasesTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    void gainOfExactlyOneR() {
        // 8 000 / 8 000 = 1 → 1.0000
        assertEquals(Optional.of(bd("1.0000")), RMultiple.of(bd("8000"), bd("8000")));
    }

    @Test
    void lossOfTwoAndAHalfRIsNotClipped() {
        // −20 000 / 8 000 = −2.5 → −2.5000 (beyond −1R, kept as is)
        assertEquals(Optional.of(bd("-2.5000")), RMultiple.of(bd("-20000"), bd("8000")));
    }

    @Test
    void zeroResultIsZeroR() {
        // 0 / 8 000 = 0 → 0.0000
        assertEquals(Optional.of(bd("0.0000")), RMultiple.of(BigDecimal.ZERO, bd("8000")));
    }

    @Test
    void thirdsRoundHalfUpAtScaleFour() {
        // 3 000 / 9 000 = 0.33333… → 0.3333; 6 000 / 9 000 = 0.66666… → 0.6667
        assertEquals(Optional.of(bd("0.3333")), RMultiple.of(bd("3000"), bd("9000")));
        assertEquals(Optional.of(bd("0.6667")), RMultiple.of(bd("6000"), bd("9000")));
        // −6 000 / 9 000 = −0.66666… → −0.6667 (HALF_UP rounds away from zero on the magnitude)
        assertEquals(Optional.of(bd("-0.6667")), RMultiple.of(bd("-6000"), bd("9000")));
    }

    @Test
    void exactHalfAtTheFifthDecimalRoundsUp() {
        // 1.00005 / 1 = 1.00005 → 1.0001; −1.00005 / 1 → −1.0001; 1.00004 / 1 → 1.0000
        assertEquals(Optional.of(bd("1.0001")), RMultiple.of(bd("1.00005"), BigDecimal.ONE));
        assertEquals(Optional.of(bd("-1.0001")), RMultiple.of(bd("-1.00005"), BigDecimal.ONE));
        assertEquals(Optional.of(bd("1.0000")), RMultiple.of(bd("1.00004"), BigDecimal.ONE));
    }

    @Test
    void nullOrNonPositiveRiskGivesEmpty() {
        assertTrue(RMultiple.of(bd("8000"), null).isEmpty());
        assertTrue(RMultiple.of(bd("8000"), BigDecimal.ZERO).isEmpty());
        assertTrue(RMultiple.of(bd("8000"), bd("0.0000")).isEmpty());
        assertTrue(RMultiple.of(bd("8000"), bd("-8000")).isEmpty());
        assertTrue(RMultiple.of(BigDecimal.ZERO, null).isEmpty());
    }
}
