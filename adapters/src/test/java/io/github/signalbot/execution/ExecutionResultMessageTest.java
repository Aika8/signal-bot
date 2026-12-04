package io.github.signalbot.execution;

import io.github.signalbot.execution.ExecutionResult.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** The exact operator-facing text of {@link ExecutionResult#message()} for every {@link Outcome}. */
class ExecutionResultMessageTest {

    private static final long ID = 42L;

    /** One case per outcome: the result to render and the exact text expected. */
    private record Case(ExecutionResult result, String expected) {
    }

    private static final Map<Outcome, Case> CASES = cases();

    private static Map<Outcome, Case> cases() {
        Map<Outcome, Case> m = new EnumMap<>(Outcome.class);
        m.put(Outcome.FILLED, new Case(
                new ExecutionResult(ID, Outcome.FILLED, ExecutionState.FILLED, new BigDecimal("123.45"), null),
                "Filled at 123.45."));
        m.put(Outcome.SKIPPED, new Case(
                new ExecutionResult(ID, Outcome.SKIPPED, ExecutionState.SKIPPED, null, null),
                "Skipped."));
        m.put(Outcome.NOT_PENDING, new Case(
                new ExecutionResult(ID, Outcome.NOT_PENDING, ExecutionState.EXPIRED, null, null),
                "Execution 42 is already EXPIRED; nothing changed."));
        m.put(Outcome.NOT_FOUND, new Case(
                new ExecutionResult(ID, Outcome.NOT_FOUND, null, null, null),
                "Execution 42 not found."));
        m.put(Outcome.NO_PRICE, new Case(
                new ExecutionResult(ID, Outcome.NO_PRICE, ExecutionState.PENDING, null, null),
                "No last price available; not filled. Reply with a price."));
        m.put(Outcome.FAILED, new Case(
                new ExecutionResult(ID, Outcome.FAILED, ExecutionState.FAILED, null, "no position to sell"),
                "Fill failed: no position to sell. Execution 42 marked FAILED; paper wallet unchanged."));
        return m;
    }

    @ParameterizedTest
    @EnumSource(Outcome.class)
    void messageIsExact(Outcome outcome) {
        Case c = CASES.get(outcome);
        assertNotNull(c, "no message test for outcome " + outcome);
        assertEquals(c.expected(), c.result().message());
    }

    @Test
    void everyOutcomeHasAMessageTest() {
        assertEquals(EnumSet.allOf(Outcome.class), CASES.keySet());
    }

    @Test
    void casesRenderTheirOwnOutcome() {
        CASES.forEach((outcome, c) -> assertEquals(outcome, c.result().outcome()));
    }
}
