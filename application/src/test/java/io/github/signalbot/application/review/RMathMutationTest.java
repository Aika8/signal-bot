package io.github.signalbot.application.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Kills the mutants of {@link RMultiple} and {@link Expectancy} that the other tests let survive
 * (docs/backlog/reports/SB-715.md).
 */
class RMathMutationTest {

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    @Test
    void eachNullAmountOfTheNetResultIsAnIllegalArgument() {
        BigDecimal one = BigDecimal.ONE;
        assertThrows(IllegalArgumentException.class, () -> RMultiple.netResultKzt(one, null, one, one, one));
        assertThrows(IllegalArgumentException.class, () -> RMultiple.netResultKzt(one, one, null, one, one));
        assertThrows(IllegalArgumentException.class, () -> RMultiple.netResultKzt(one, one, one, null, one));
        assertThrows(IllegalArgumentException.class, () -> RMultiple.netResultKzt(one, one, one, one, null));
    }

    @Test
    void proratedBuyFeeRoundsUpWhenTheRestIsAboveHalf() {
        // 2 × 1 / 3 = 0.66666… → 0.6667 (rounding down would give 0.6666)
        assertEquals(bd("-0.6667"), RMultiple.netResultKzt(bd("0"), bd("0"), bd("2"), bd("1"), bd("3")));
    }

    @Test
    void proratedBuyFeeTieAtTheFifthDecimalRoundsAwayFromZero() {
        // 1 × 1 / 20000 = 0.00005 → 0.0001 (half-even or down would give 0.0000)
        assertEquals(bd("-0.0001"), RMultiple.netResultKzt(bd("0"), bd("0"), bd("1"), bd("1"), bd("20000")));
    }

    @Test
    void expectancyTiesAtTheFifthDecimalRoundHalfUpNotHalfEven() {
        // 1 win of 0.0001R among 32 trades: win rate 1/32 = 0.03125 → 0.0313
        List<BigDecimal> rs = new ArrayList<>();
        rs.add(bd("0.0001"));
        for (int i = 0; i < 31; i++) {
            rs.add(BigDecimal.ZERO);
        }
        Expectancy e = Expectancy.of(rs);
        assertEquals(bd("0.0313"), e.winRate());
        assertEquals(bd("0.0001"), e.avgWin());
    }

    @Test
    void expectancyTieInTheAveragesRoundsHalfUp() {
        // avg win 0.00005 → 0.0001; avg loss 0.00025 → 0.0003; E = (0.00005 − 0.00025) / 2 = −0.0001
        Expectancy e = Expectancy.of(List.of(bd("0.00005"), bd("-0.00025")));
        assertEquals(bd("0.5000"), e.winRate());
        assertEquals(bd("0.0001"), e.avgWin());
        assertEquals(bd("0.0003"), e.avgLoss());
        assertEquals(bd("-0.0001"), e.expectancy());
    }
}
