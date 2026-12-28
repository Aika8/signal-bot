package io.github.signalbot.application.backtest;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D-012 §3: an exit sold through a stop-limit order. Stop 100, limit 2 % below it = 98. */
class BarFillsLimitExitTest {

    private static final BigDecimal TWO_PCT = new BigDecimal("0.02");

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static DailyBar bar(String open, String high, String low, String close) {
        return new DailyBar(LocalDate.of(2024, 1, 2), d(open), d(high), d(low), d(close), 1_000);
    }

    private static Optional<BarFills.LimitExit> stopAt100(DailyBar bar, boolean entryBar, BigDecimal pct) {
        ExitGuard guard = new ExitGuard();
        guard.arm("AAA", d("100"), null);
        return BarFills.limitExit(guard, "AAA", bar, entryBar, pct);
    }

    private static void assertPrice(String expected, Optional<BarFills.LimitExit> exit) {
        BigDecimal actual = exit.orElseThrow().price().orElseThrow();
        assertEquals(0, d(expected).compareTo(actual), "expected " + expected + ", was " + actual);
    }

    @Test
    void stopInsideTheBarFillsAtTheLevelLikeAMarketExit() {
        Optional<BarFills.LimitExit> exit = stopAt100(bar("105", "106", "97", "99"), false, TWO_PCT);

        assertEquals(ExitType.EXIT_STOP, exit.orElseThrow().type());
        assertPrice("99.9", exit); // 100 less 10 bps
    }

    @Test
    void slippageNeverTakesTheFillBelowTheLimit() {
        assertPrice("100", stopAt100(bar("105", "106", "97", "99"), false, BigDecimal.ZERO));
    }

    @Test
    void openBetweenTheLimitAndTheStopFillsAtTheOpen() {
        assertPrice("98.901", stopAt100(bar("99", "99.5", "90", "91"), false, TWO_PCT));
    }

    @Test
    void openExactlyAtTheLimitFillsAtTheLimit() {
        assertPrice("98", stopAt100(bar("98", "98", "90", "91"), false, TWO_PCT));
    }

    @Test
    void gapBelowTheLimitFillsAtTheLimitWhenThePriceComesBackAboveIt() {
        assertPrice("98", stopAt100(bar("95", "98.01", "90", "91"), false, TWO_PCT));
    }

    @Test
    void gapBelowTheLimitThatOnlyTouchesItIsNotFilled() {
        Optional<BarFills.LimitExit> exit = stopAt100(bar("95", "98", "90", "91"), false, TWO_PCT);

        assertEquals(ExitType.EXIT_STOP, exit.orElseThrow().type());
        assertTrue(exit.get().price().isEmpty());
    }

    @Test
    void entryBarStopFillsAtTheLevel() {
        assertPrice("99.9", stopAt100(bar("105", "106", "90", "104"), true, TWO_PCT));
    }

    @Test
    void trailingExitGappingBelowItsLimitIsNotFilled() {
        ExitGuard guard = new ExitGuard();
        // best 130, offset 10: level 120, limit 117.6
        guard.restore("AAA", d("100"), new TrailingLevels(d("120"), d("10"), d("1")), d("130"), true);

        BarFills.LimitExit exit = BarFills.limitExit(guard, "AAA", bar("110", "117", "105", "106"), false, TWO_PCT)
                .orElseThrow();

        assertEquals(ExitType.EXIT_TRAIL, exit.type());
        assertTrue(exit.price().isEmpty());
    }

    @Test
    void noExitWhenNoLevelIsReached() {
        assertTrue(stopAt100(bar("105", "106", "101", "102"), false, TWO_PCT).isEmpty());
    }

    @Test
    void refusesAMissingLimit() {
        assertThrows(NullPointerException.class, () -> stopAt100(bar("105", "106", "97", "99"), false, null));
    }
}
