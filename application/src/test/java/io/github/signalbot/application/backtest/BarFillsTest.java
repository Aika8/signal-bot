package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.BarFills.Fill;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-010: the exit fill of one adjusted bar (D-010 §3). Slippage 10 bps: a sell fills at price × 0.999. */
class BarFillsTest {

    private static final String SYM = "XYZ";

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static DailyBar bar(String open, String high, String low, String close) {
        return new DailyBar(LocalDate.of(2024, 3, 5), bd(open), bd(high), bd(low), bd(close), 1_000);
    }

    private static void assertFill(ExitType type, String price, Optional<Fill> fill) {
        Fill f = fill.orElseThrow();
        assertEquals(type, f.type());
        assertEquals(0, bd(price).compareTo(f.price()), () -> "fill price " + f.price() + ", expected " + price);
    }

    private static ExitGuard activatedTrailing(String stop, String best, String offset) {
        ExitGuard guard = new ExitGuard();
        guard.restore(SYM, bd(stop), new TrailingLevels(bd("1"), bd(offset), bd("0.5")), bd(best), true);
        return guard;
    }

    @Test
    void slippageIsTenBasisPoints() {
        assertEquals(10, BarFills.SLIPPAGE_BPS);
    }

    @Test
    void stopGapAtTheOpenFillsAtTheOpen() {
        ExitGuard guard = new ExitGuard();
        guard.arm(SYM, bd("100"), null);
        // open 95 ≤ stop 100 → fills at the open, not the stop: 95 × 0.999 = 94.905
        assertFill(ExitType.EXIT_STOP, "94.905", BarFills.exit(guard, SYM, bar("95", "97", "94", "96"), false));
    }

    @Test
    void stopInsideTheBarFillsAtTheStopLevel() {
        ExitGuard guard = new ExitGuard();
        guard.arm(SYM, bd("100"), null);
        // open 102 > 100; low 98 ≤ 100 → the stop level: 100 × 0.999 = 99.9
        assertFill(ExitType.EXIT_STOP, "99.9", BarFills.exit(guard, SYM, bar("102", "103", "98", "101"), false));
    }

    @Test
    void trailingExitAtTheOpenFillsAtTheOpen() {
        ExitGuard guard = activatedTrailing("90", "120", "5");
        // exit level 120 − 5 = 115; open 112 < 115 → fills at the open: 112 × 0.999 = 111.888
        assertFill(ExitType.EXIT_TRAIL, "111.888", BarFills.exit(guard, SYM, bar("112", "113", "111", "112"), false));
    }

    @Test
    void trailingExitOnTheLowFillsAtItsLevel() {
        ExitGuard guard = activatedTrailing("90", "120", "5");
        // open 118 ≥ 115; low 114 < 115 → the level 115: 115 × 0.999 = 114.885
        assertFill(ExitType.EXIT_TRAIL, "114.885", BarFills.exit(guard, SYM, bar("118", "119", "114", "116"), false));
    }

    @Test
    void trailingExitOnTheCloseUsesTheBestSetByTheHigh() {
        ExitGuard guard = activatedTrailing("90", "120", "5");
        // open 121 → best 121; low 120 ≥ 116; high 130 → best 130; close 124 < 125 → level 125 × 0.999 = 124.875
        assertFill(ExitType.EXIT_TRAIL, "124.875", BarFills.exit(guard, SYM, bar("121", "130", "120", "124"), false));
    }

    @Test
    void fixedTakeProfitInsideTheBarFillsAtItsLevel() {
        ExitGuard guard = new ExitGuard();
        guard.arm(SYM, bd("100"), bd("120"));
        // open 115, low 114: nothing; high 122 ≥ 120 → the level 120: 120 × 0.999 = 119.88
        assertFill(ExitType.EXIT_TP, "119.88", BarFills.exit(guard, SYM, bar("115", "122", "114", "121"), false));
    }

    @Test
    void lowHittingTheStopBeforeTheHighSetsANewBestGivesTheStop() {
        ExitGuard guard = activatedTrailing("100", "108", "10");
        // trailing level 108 − 10 = 98. Open 105: nothing. Low 99 ≤ stop 100 → stop at 100 × 0.999 = 99.9.
        // Had the high (130 → best 130) come first, the close 118 < 120 would have given a trailing exit at 120.
        assertFill(ExitType.EXIT_STOP, "99.9", BarFills.exit(guard, SYM, bar("105", "130", "99", "118"), false));
    }

    @Test
    void noExitGivesEmpty() {
        ExitGuard guard = new ExitGuard();
        guard.arm(SYM, bd("100"), bd("120"));
        assertTrue(BarFills.exit(guard, SYM, bar("105", "110", "101", "108"), false).isEmpty());
    }

    @Test
    void unarmedSymbolGivesEmpty() {
        assertTrue(BarFills.exit(new ExitGuard(), SYM, bar("1", "200", "0.5", "100"), false).isEmpty());
    }

    @Test
    void onlyTheFirstExitOfTheBarCounts() {
        ExitGuard guard = new ExitGuard();
        guard.arm(SYM, bd("100"), bd("120"));
        // low 98 → stop; the high 125 would hit the take-profit, but the bar has already exited
        assertFill(ExitType.EXIT_STOP, "99.9", BarFills.exit(guard, SYM, bar("104", "125", "98", "110"), false));
    }

    @Test
    void entryBarStopOnTheLowFillsAtTheStopLevel() {
        ExitGuard guard = new ExitGuard();
        guard.arm(SYM, bd("100"), null);
        // entry at the open 104; low 99 ≤ 100 → the stop level: 99.9
        assertFill(ExitType.EXIT_STOP, "99.9", BarFills.exit(guard, SYM, bar("104", "106", "99", "105"), true));
    }

    @Test
    void entryBarIgnoresTheHigh() {
        ExitGuard guard = new ExitGuard();
        guard.arm(SYM, bd("100"), bd("105"));
        // high 106 ≥ take-profit 105, but on the entry bar only the low (101 > stop) is checked
        assertTrue(BarFills.exit(guard, SYM, bar("103", "106", "101", "104"), true).isEmpty());
    }

    @Test
    void entryBarIgnoresATrailingSignal() {
        ExitGuard guard = activatedTrailing("90", "110", "5");
        // low 103 < 110 − 5 = 105 would be a trailing exit, but on the entry bar only a stop may fire
        assertTrue(BarFills.exit(guard, SYM, bar("104", "104", "103", "104"), true).isEmpty());
    }

    @Test
    void entryBarDoesNotActivateTrailingOnTheHigh() {
        ExitGuard guard = new ExitGuard();
        guard.armTrailing(SYM, bd("90"), new TrailingLevels(bd("110"), bd("5"), bd("0.5")));
        // high 112 ≥ activation 110 is not fed on the entry bar; the low 99 is below the activation
        assertTrue(BarFills.exit(guard, SYM, bar("100", "112", "99", "101"), true).isEmpty());
        assertFalse(guard.state(SYM).orElseThrow().activated());
    }
}
