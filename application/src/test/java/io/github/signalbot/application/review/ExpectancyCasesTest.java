package io.github.signalbot.application.review;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Hand-checked cases for {@link Expectancy} (SB-239), next to {@code ExpectancyTest} (SB-016). Every expected value
 * is worked out by hand in the comment above it, with {@code E = (Σ wins − Σ |losses|) / n}, scale 4, HALF_UP.
 */
class ExpectancyCasesTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    void noTradesGiveZeroInEveryField() {
        Expectancy e = Expectancy.of(List.of());
        assertEquals(new Expectancy(0, 0, 0, bd("0.0000"), bd("0.0000"), bd("0.0000"), bd("0.0000")), e);
    }

    @Test
    void onlyWinners() {
        // 1 + 2.5 + 0.5 = 4 over 3 trades: winRate 3/3 = 1, avgWin 4/3 = 1.3333, no losses → avgLoss 0,
        // E = (4 − 0) / 3 = 1.3333
        Expectancy e = Expectancy.of(List.of(bd("1"), bd("2.5"), bd("0.5")));
        assertEquals(new Expectancy(3, 3, 0, bd("1.0000"), bd("1.3333"), bd("0.0000"), bd("1.3333")), e);
    }

    @Test
    void onlyLosers() {
        // −1, −1, −0.25: Σ|losses| = 2.25 over 3 trades: winRate 0, avgWin 0, avgLoss 2.25/3 = 0.75,
        // E = (0 − 2.25) / 3 = −0.75
        Expectancy e = Expectancy.of(List.of(bd("-1"), bd("-1"), bd("-0.25")));
        assertEquals(new Expectancy(3, 0, 3, bd("0.0000"), bd("0.0000"), bd("0.7500"), bd("-0.7500")), e);
    }

    @Test
    void singleZeroRTradeIsNeitherWinNorLoss() {
        // n = 1, no wins, no losses: every rate and average is 0, E = 0 / 1 = 0
        Expectancy e = Expectancy.of(List.of(bd("0")));
        assertEquals(new Expectancy(1, 0, 0, bd("0.0000"), bd("0.0000"), bd("0.0000"), bd("0.0000")), e);
    }

    @Test
    void zeroRTradesCountInNAndDiluteRatesButNotAverages() {
        // 2, 0, 0.00, −1: n = 4, one win, one loss (both zeros, whatever their scale, are neither).
        // winRate 1/4 = 0.25, avgWin 2, avgLoss 1, E = (2 − 1) / 4 = 0.25
        Expectancy withZeros = Expectancy.of(List.of(bd("2"), bd("0"), bd("0.00"), bd("-1")));
        assertEquals(new Expectancy(4, 1, 1, bd("0.2500"), bd("2.0000"), bd("1.0000"), bd("0.2500")), withZeros);

        // the same trades without the zeros: winRate 1/2 = 0.5, same averages, E = (2 − 1) / 2 = 0.5
        Expectancy withoutZeros = Expectancy.of(List.of(bd("2"), bd("-1")));
        assertEquals(new Expectancy(2, 1, 1, bd("0.5000"), bd("2.0000"), bd("1.0000"), bd("0.5000")), withoutZeros);
    }

    @Test
    void orderOfTradesDoesNotChangeTheResult() {
        // 2, −1, 0, 1.5, −0.5: n = 5, wins 2 (Σ 3.5), losses 2 (Σ|.| 1.5).
        // winRate 2/5 = 0.4, avgWin 3.5/2 = 1.75, avgLoss 1.5/2 = 0.75, E = (3.5 − 1.5) / 5 = 0.4
        List<BigDecimal> trades = List.of(bd("2"), bd("-1"), bd("0"), bd("1.5"), bd("-0.5"));
        Expectancy expected = new Expectancy(5, 2, 2, bd("0.4000"), bd("1.7500"), bd("0.7500"), bd("0.4000"));
        assertEquals(expected, Expectancy.of(trades));

        List<BigDecimal> reversed = new ArrayList<>(trades);
        Collections.reverse(reversed);
        assertEquals(expected, Expectancy.of(reversed));

        // losses first, then the zero, then the wins
        assertEquals(expected, Expectancy.of(List.of(bd("-0.5"), bd("-1"), bd("0"), bd("1.5"), bd("2"))));

        // every rotation of the list
        for (int shift = 1; shift < trades.size(); shift++) {
            List<BigDecimal> rotated = new ArrayList<>(trades);
            Collections.rotate(rotated, shift);
            assertEquals(expected, Expectancy.of(rotated), "rotation by " + shift);
        }
    }
}
