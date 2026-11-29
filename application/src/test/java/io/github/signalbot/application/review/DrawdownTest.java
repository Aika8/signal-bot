package io.github.signalbot.application.review;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DrawdownTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static List<BigDecimal> rs(String... vs) {
        return Arrays.stream(vs).map(BigDecimal::new).toList();
    }

    @Test
    void backlogExample() {
        // curve: 1, 0, -1, 1, 0, -1, -2, -1.5 → peak 1, trough -2
        Drawdown d = Drawdown.of(rs("1", "-1", "-1", "2", "-1", "-1", "-1", "0.5"));
        assertEquals(bd("3.0000"), d.maxDrawdownR());
        assertEquals(3, d.longestLosingStreak());
    }

    @Test
    void noTradesGiveZero() {
        Drawdown d = Drawdown.of(List.of());
        assertEquals(0, d.maxDrawdownR().signum());
        assertEquals(0, d.longestLosingStreak());
    }

    @Test
    void onlyWinnersGiveZero() {
        Drawdown d = Drawdown.of(rs("1", "2.5", "0.3"));
        assertEquals(0, d.maxDrawdownR().signum());
        assertEquals(0, d.longestLosingStreak());
    }

    @Test
    void lossesBeforeAnyWinCountFromZero() {
        Drawdown d = Drawdown.of(rs("-1", "-0.5", "3"));
        assertEquals(bd("1.5000"), d.maxDrawdownR());
        assertEquals(2, d.longestLosingStreak());
    }

    @Test
    void zeroRTradeEndsALosingStreak() {
        Drawdown d = Drawdown.of(rs("-1", "-1", "0", "-1", "-1"));
        assertEquals(2, d.longestLosingStreak());
        assertEquals(bd("4.0000"), d.maxDrawdownR());
    }

    @Test
    void laterDeeperFallFromAHigherPeakWins() {
        Drawdown d = Drawdown.of(rs("-1", "5", "-2", "-1.25"));
        assertEquals(bd("3.2500"), d.maxDrawdownR());
    }

    @Test
    void nullsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> Drawdown.of(null));
        assertThrows(IllegalArgumentException.class, () -> Drawdown.of(Arrays.asList(bd("1"), null)));
    }
}
