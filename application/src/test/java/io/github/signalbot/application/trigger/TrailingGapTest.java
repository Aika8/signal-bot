package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Gaps and equal prices for the trailing take-profit of {@link ExitGuard} (D-004), through its public API only
 * ({@code armTrailing}, {@code onPrice}, {@code state}, {@code disarm}).
 *
 * <p>Every row: stop 96, activation 108, offset 2, spread 0.2. All ticks but the last must fire nothing; the last
 * tick gives the row's expected signal (or none). {@code DISARM} in the ticks disarms the symbol at that point.
 */
class TrailingGapTest {

    private static final String SYMBOL = "AAPL";
    private static final String DISARM = "DISARM";
    private static final BigDecimal STOP = bd("96");
    private static final TrailingLevels LEVELS = new TrailingLevels(bd("108"), bd("2"), bd("0.2"));

    /**
     * @param ticks         prices in order (or {@link #DISARM}); the last one is the tick under test
     * @param type          the expected signal on the last tick, or {@code null} for none
     * @param level         the expected signal level (stop, or best − offset)
     * @param limit         the expected suggested limit, or {@code null}
     * @param stateAfter    the expected trailing state after the last tick, or {@code null} when nothing is armed
     */
    record Row(List<String> ticks, ExitType type, String level, String limit, TrailingState stateAfter) {

        static Row of(String ticks, ExitType type, String level, String limit, TrailingState stateAfter) {
            return new Row(Arrays.asList(ticks.split(" ")), type, level, limit, stateAfter);
        }
    }

    static Stream<Arguments> rows() {
        return Stream.of(
                named("107 -> 112 (activates, best 112) -> 110 exactly best-offset: no exit (strict <)",
                        Row.of("107 112 110", null, null, null, new TrailingState(bd("112"), true))),
                named("107 -> 112 (activates, best 112) -> 109.99 below best-offset: EXIT_TRAIL at 110",
                        Row.of("107 112 109.99", ExitType.EXIT_TRAIL, "110", "109.79",
                                new TrailingState(bd("112"), true))),
                named("112 (activates) -> 95 gap under stop 96: EXIT_STOP at the stop level 96",
                        Row.of("112 95", ExitType.EXIT_STOP, "96", null, new TrailingState(bd("112"), true))),
                named("112 (activates, best 112) -> 112 new best equal to old best: no change",
                        Row.of("112 112", null, null, null, new TrailingState(bd("112"), true))),
                named("112 (activates) -> disarm -> 109 below best-offset: nothing fires",
                        Row.of("112 DISARM 109", null, null, null, null)));
    }

    private static Arguments named(String name, Row row) {
        return Arguments.of(
                Named.of(name, row));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void lastTickGivesTheExpectedSignal(Row row) {
        ExitGuard guard = new ExitGuard();
        guard.armTrailing(SYMBOL, STOP, LEVELS);

        Optional<ExitSignal> last = Optional.empty();
        List<String> ticks = row.ticks();
        for (int i = 0; i < ticks.size(); i++) {
            String tick = ticks.get(i);
            if (DISARM.equals(tick)) {
                guard.disarm(SYMBOL);
                continue;
            }
            Optional<ExitSignal> signal = guard.onPrice(SYMBOL, bd(tick));
            if (i < ticks.size() - 1) {
                assertTrue(signal.isEmpty(), "tick " + tick + " must fire nothing but gave " + signal);
            } else {
                last = signal;
            }
        }

        if (row.type() == null) {
            assertTrue(last.isEmpty(), "expected no signal but got " + last);
        } else {
            ExitSignal s = last.orElseThrow(() -> new AssertionError("expected " + row.type() + " but got none"));
            assertEquals(SYMBOL, s.symbol());
            assertEquals(row.type(), s.type());
            assertBd(ticks.get(ticks.size() - 1), s.triggerPrice());
            assertBd(row.level(), s.level());
            if (row.limit() == null) {
                assertNull(s.suggestedLimit());
            } else {
                assertBd(row.limit(), s.suggestedLimit());
            }
        }

        if (row.stateAfter() == null) {
            assertTrue(guard.state(SYMBOL).isEmpty(), "nothing should be armed");
        } else {
            TrailingState state = guard.state(SYMBOL).orElseThrow();
            assertEquals(row.stateAfter().activated(), state.activated());
            assertBd(row.stateAfter().best().toPlainString(), state.best());
        }
    }

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static void assertBd(String expected, BigDecimal actual) {
        assertEquals(0, bd(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }
}
