package io.github.signalbot.decision;

import io.github.signalbot.domain.port.DecisionFailedException;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The NO VERDICT text for a malformed reply names the problem and shows the reply, not Jackson's location. */
class ClaudeVerdictParserMessageTest {

    private static final Instant NOW = Instant.parse("2026-12-10T15:00:00Z");

    private final ClaudeVerdictParser parser = new ClaudeVerdictParser();

    @Test
    void unquotedFieldNameGivesOneLineReasonAndReplyStart() {
        String reply = "{action: \"BUY\", \"quantity\": 5, \"confidence\": 0.7}";

        DecisionFailedException e = assertThrows(DecisionFailedException.class,
                () -> parser.parse(reply, "AAPL", NOW));

        String m = e.getMessage();
        assertTrue(m.startsWith("invalid JSON in response: Unexpected character"), m);
        assertTrue(m.endsWith(" — reply starts: {action: \"BUY\", \"quantity\": 5, \"confidence\": 0.7}"), m);
        assertNoJacksonInternals(m);
        assertNotNull(e.getCause(), "the Jackson exception stays the cause");
    }

    @Test
    void replyCutOffMidObjectGivesOneLineMessage() {
        DecisionFailedException e = assertThrows(DecisionFailedException.class,
                () -> parser.parse("{\"action\":\"BUY\",\"quantity\":5", "AAPL", NOW));

        assertNoJacksonInternals(e.getMessage());
    }

    @Test
    void truncatedInsideBracesGivesOneLineMessage() {
        DecisionFailedException e = assertThrows(DecisionFailedException.class,
                () -> parser.parse("{\"action\":\"BUY\",\"meta\":{\"q\":5}", "AAPL", NOW));

        String m = e.getMessage();
        assertTrue(m.startsWith("invalid JSON in response: "), m);
        assertTrue(m.endsWith(" — reply starts: {\"action\":\"BUY\",\"meta\":{\"q\":5}"), m);
        assertNoJacksonInternals(m);
    }

    private static void assertNoJacksonInternals(String m) {
        assertFalse(m.contains("REDACTED"), m);
        assertFalse(m.contains("StreamReadFeature"), m);
        assertFalse(m.contains("[Source:"), m);
        assertFalse(m.contains("\n") || m.contains("\r"), m);
    }
}
