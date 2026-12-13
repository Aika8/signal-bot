package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The property the restart (SB-013) relies on: a trailing exit run through one {@link ExitGuard} gives the same
 * first exit (type, tick, price, level, suggested limit) as running half of the path, reading
 * {@link ExitGuard#state}, arming a fresh guard with {@link ExitGuard#restore} and running the rest. Public API only.
 */
class TrailingRestoreTest {

    private static final String SYMBOL = "AAPL";
    private static final int PATHS = 200;
    private static final long SEED = 20261213L;

    /** The first exit of a run and the tick (0-based index into the path) it fired on. */
    private record Exit(int tick, ExitSignal signal) {
    }

    /** One random path with its levels. */
    private record Case(BigDecimal stop, TrailingLevels levels, List<BigDecimal> prices) {
    }

    @Test
    void restoreGivesTheSameExitAsNeverStopping() {
        Random random = new Random(SEED);
        int exitsAfterSplit = 0;
        int trailExitsAfterSplit = 0;
        int activatedAtSplit = 0;
        for (int i = 0; i < PATHS; i++) {
            Case c = randomCase(random);
            int half = c.prices().size() / 2;

            Optional<Exit> uninterrupted = runUninterrupted(c);
            SplitRun split = runSplit(c, half);

            assertEquals(uninterrupted, split.exit(), "path " + i + ": " + c);
            if (split.exit().isPresent() && split.exit().get().tick() >= half) {
                exitsAfterSplit++;
                if (split.exit().get().signal().type() == ExitType.EXIT_TRAIL) {
                    trailExitsAfterSplit++;
                }
            }
            if (split.activatedAtSplit()) {
                activatedAtSplit++;
            }
        }
        // The property must be exercised, not met vacuously: many paths reach the split without an exit, some
        // already activated there, and some fire the trailing exit only after the restore.
        assertTrue(exitsAfterSplit >= 20, "exits after the split: " + exitsAfterSplit);
        assertTrue(activatedAtSplit >= 20, "paths activated at the split: " + activatedAtSplit);
        assertTrue(trailExitsAfterSplit >= 10, "trailing exits after the split: " + trailExitsAfterSplit);
    }

    private static Optional<Exit> runUninterrupted(Case c) {
        ExitGuard guard = new ExitGuard();
        guard.armTrailing(SYMBOL, c.stop(), c.levels());
        return firstExit(guard, c.prices(), 0, c.prices().size());
    }

    private record SplitRun(Optional<Exit> exit, boolean activatedAtSplit) {
    }

    private static SplitRun runSplit(Case c, int half) {
        ExitGuard first = new ExitGuard();
        first.armTrailing(SYMBOL, c.stop(), c.levels());
        Optional<Exit> early = firstExit(first, c.prices(), 0, half);
        if (early.isPresent()) {
            // The position exits before the restart; nothing is left to restore.
            return new SplitRun(early, false);
        }
        TrailingState state = first.state(SYMBOL).orElseThrow();

        ExitGuard second = new ExitGuard();
        second.restore(SYMBOL, c.stop(), c.levels(), state.best(), state.activated());
        return new SplitRun(firstExit(second, c.prices(), half, c.prices().size()), state.activated());
    }

    private static Optional<Exit> firstExit(ExitGuard guard, List<BigDecimal> prices, int from, int to) {
        for (int tick = from; tick < to; tick++) {
            Optional<ExitSignal> signal = guard.onPrice(SYMBOL, prices.get(tick));
            if (signal.isPresent()) {
                return Optional.of(new Exit(tick, signal.get()));
            }
        }
        return Optional.empty();
    }

    /**
     * Entry 100, stop 100 − R, activation 100 + 2R, offset and spread from an ATR in [1, 3) (D-004 shape); a random
     * walk in cents with a slight upward drift so a good share of paths activate.
     */
    private static Case randomCase(Random random) {
        BigDecimal entry = new BigDecimal("100.00");
        BigDecimal atr = cents(100 + random.nextInt(200));
        BigDecimal r = atr.multiply(new BigDecimal("2"));
        BigDecimal stop = entry.subtract(r);
        TrailingLevels levels = new TrailingLevels(
                entry.add(r.multiply(new BigDecimal("2"))), atr, atr.multiply(new BigDecimal("0.1")));

        int length = 20 + random.nextInt(181);
        List<BigDecimal> prices = new ArrayList<>(length);
        BigDecimal price = entry;
        for (int i = 0; i < length; i++) {
            price = price.add(cents(random.nextInt(161) - 70));
            if (price.signum() <= 0) {
                price = cents(1);
            }
            prices.add(price);
        }
        return new Case(stop, levels, List.copyOf(prices));
    }

    private static BigDecimal cents(int cents) {
        return BigDecimal.valueOf(cents, 2);
    }
}
