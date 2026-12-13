package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Properties of the trailing take-profit in {@link ExitGuard} (D-004) over random price paths. Entry 100, stop 96,
 * activation 108 ({@code entry + 2R}), offset 2, spread 0.2 — the starting values with R = 4 and ATR = 2.
 *
 * <p>Each path is a random walk from 100 with a step drawn uniformly from −1.50 … +1.50 (whole cents), 300 ticks,
 * from one fixed seed. A path stops at its first signal, as {@code ExitGuardHandler} disarms on any exit; the rest of
 * the path is still fed to the disarmed guard to show nothing else fires.
 */
class TrailingPropertyTest {

    private static final long SEED = 20261213L;
    private static final int PATHS = 500;
    private static final int TICKS = 300;
    private static final String SYMBOL = "PROP";

    private static final BigDecimal ENTRY = bd("100");
    private static final BigDecimal STOP = bd("96");
    private static final BigDecimal ACTIVATION = bd("108");
    private static final BigDecimal MIN_TRAIL_LEVEL = bd("106");
    private static final TrailingLevels LEVELS = new TrailingLevels(ACTIVATION, bd("2"), bd("0.2"));

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    @Test
    void randomPathsKeepTheTrailingProperties() {
        Random random = new Random(SEED);
        int trailExits = 0;
        int stopExits = 0;
        for (int p = 0; p < PATHS; p++) {
            List<BigDecimal> path = randomPath(random);
            PathResult r = run(path);
            String where = "seed " + SEED + ", path " + p;

            if (r.exits() > 1) {
                fail(where + ": " + r.exits() + " exits; ticks around the first one: " + around(path, r.exitTick()));
            }
            if (r.signal() == null) {
                continue;
            }
            ExitSignal s = r.signal();
            String context = where + ", tick " + r.exitTick() + ", " + s + "; ticks around the exit: "
                    + around(path, r.exitTick());
            if (s.type() == ExitType.EXIT_TRAIL) {
                trailExits++;
                assertTrue(r.activationTick() >= 0 && r.activationTick() < r.exitTick(),
                        "EXIT_TRAIL before any price >= 108 was seen: " + context);
                assertTrue(s.triggerPrice().compareTo(s.level()) < 0,
                        "EXIT_TRAIL price not below its level: " + context);
                assertTrue(s.level().compareTo(MIN_TRAIL_LEVEL) >= 0,
                        "EXIT_TRAIL level below 106: " + context);
            } else {
                assertEquals(ExitType.EXIT_STOP, s.type(), "unexpected exit type: " + context);
                stopExits++;
                assertTrue(s.triggerPrice().compareTo(STOP) <= 0, "EXIT_STOP above the stop: " + context);
            }
        }
        System.out.println("TrailingPropertyTest seed " + SEED + ": " + PATHS + " paths, " + trailExits
                + " EXIT_TRAIL, " + stopExits + " EXIT_STOP, " + (PATHS - trailExits - stopExits) + " no exit");
        // The walk must actually reach both exits, or the properties above are checked on nothing.
        assertTrue(trailExits > 0, "seed " + SEED + ": no path reached a trailing exit");
        assertTrue(stopExits > 0, "seed " + SEED + ": no path reached the stop");
    }

    @Test
    void stopStillFiresOnAPathThatDropsAfterActivation() {
        ExitGuard guard = new ExitGuard();
        guard.armTrailing(SYMBOL, STOP, LEVELS);

        assertTrue(guard.onPrice(SYMBOL, bd("104")).isEmpty());
        assertTrue(guard.onPrice(SYMBOL, bd("109")).isEmpty());          // activates, best 109
        assertTrue(guard.state(SYMBOL).orElseThrow().activated());

        ExitSignal s = guard.onPrice(SYMBOL, bd("95")).orElseThrow();    // gap through the trail level and the stop
        assertEquals(ExitType.EXIT_STOP, s.type());
        assertEquals(0, STOP.compareTo(s.level()));
    }

    private record PathResult(int exits, ExitSignal signal, int exitTick, int activationTick) {
    }

    /** Feeds the path; disarms on the first signal like the handler and keeps feeding to count further signals. */
    private static PathResult run(List<BigDecimal> path) {
        ExitGuard guard = new ExitGuard();
        guard.armTrailing(SYMBOL, STOP, LEVELS);
        int exits = 0;
        ExitSignal first = null;
        int exitTick = -1;
        int activationTick = -1;
        for (int t = 0; t < path.size(); t++) {
            BigDecimal price = path.get(t);
            if (activationTick < 0 && price.compareTo(ACTIVATION) >= 0) {
                activationTick = t;
            }
            Optional<ExitSignal> signal = guard.onPrice(SYMBOL, price);
            if (signal.isPresent()) {
                exits++;
                if (first == null) {
                    first = signal.get();
                    exitTick = t;
                    guard.disarm(SYMBOL);
                }
            }
        }
        return new PathResult(exits, first, exitTick, activationTick);
    }

    private static List<BigDecimal> randomPath(Random random) {
        List<BigDecimal> path = new ArrayList<>(TICKS);
        BigDecimal price = ENTRY;
        for (int t = 0; t < TICKS; t++) {
            price = price.add(BigDecimal.valueOf(random.nextInt(301) - 150, 2));
            path.add(price);
        }
        return path;
    }

    private static String around(List<BigDecimal> path, int tick) {
        int from = Math.max(0, tick - 5);
        int to = Math.min(path.size(), tick + 3);
        StringBuilder sb = new StringBuilder();
        for (int t = from; t < to; t++) {
            sb.append(t == tick ? "[" + t + ": " + path.get(t) + "]" : t + ": " + path.get(t)).append(' ');
        }
        return sb.toString().trim();
    }
}
