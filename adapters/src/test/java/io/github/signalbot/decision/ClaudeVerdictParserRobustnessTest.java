package io.github.signalbot.decision;

import io.github.signalbot.domain.port.DecisionFailedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * D-001: an unusable Claude response is an error, never a default HOLD.
 * Adds only cases {@link ClaudeVerdictParserTest} lacks.
 */
class ClaudeVerdictParserRobustnessTest {

    private static final Instant NOW = Instant.parse("2026-10-23T15:00:00Z");
    private static final long SEED = 105L;
    private static final int RANDOM_CASES = 200;

    private final ClaudeVerdictParser parser = new ClaudeVerdictParser();

    private void assertFails(String text) {
        Executable call = () -> {
            ParsedVerdict p = parser.parse(text, "AAPL", NOW);
            fail("expected DecisionFailedException, got " + p.verdict().action() + " for: " + text);
        };
        assertThrows(DecisionFailedException.class, call);
    }

    @Test
    void emptyStringFails() {
        assertFails("");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "HOLD",
            "I would hold AAPL for now.",
            "action: HOLD, confidence: 0.5",
            "Closing brace only } here",
            "} reversed braces {",
    })
    void proseWithoutJsonObjectFails(String text) {
        assertFails(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"HOLD\",\"quantity\":0,\"confidence\":0.5",
            "{\"action\":\"BUY\",\"quantity\":3,\"entry\":150,\"stop\":14",
            "{\"action\":\"HOLD\",\"quantity\":0,\"confidence\":0.5,\"rationale\":\"cut off mid-sent",
            "{\"action\":\"HOLD\",\"meta\":{\"src\":\"x\"},\"confidence\":",
            "{\"action\":\"HOLD\",\"quantity\":0,\"conf}",
            "{",
    })
    void truncatedJsonFails(String text) {
        assertFails(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"\",\"quantity\":0,\"confidence\":0.5}",
            "{\"action\":\"   \",\"quantity\":0,\"confidence\":0.5}",
            "{\"action\":null,\"quantity\":0,\"confidence\":0.5}",
            "{\"action\":1,\"quantity\":0,\"confidence\":0.5}",
            "{\"action\":true,\"quantity\":0,\"confidence\":0.5}",
            "{\"action\":[\"HOLD\"],\"quantity\":0,\"confidence\":0.5}",
            "{\"action\":{\"type\":\"HOLD\"},\"quantity\":0,\"confidence\":0.5}",
            "{\"action\":\"BUY OR SELL\",\"quantity\":1,\"confidence\":0.5}",
            "{\"action\":\"WAIT\",\"quantity\":0,\"confidence\":0.5}",
            "{\"Action\":\"HOLD\",\"quantity\":0,\"confidence\":0.5}",
    })
    void wrongActionFails(String text) {
        assertFails(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"BUY\",\"quantity\":-3,\"confidence\":0.7}",
            "{\"action\":\"BUY\",\"quantity\":-0.0001,\"confidence\":0.7}",
            "{\"action\":\"BUY\",\"quantity\":\"-2\",\"confidence\":0.7}",
            "{\"action\":\"SELL\",\"quantity\":-1,\"confidence\":0.7}",
            "{\"action\":\"SELL\",\"quantity\":-1e3,\"confidence\":0.7}",
    })
    void tradeWithNegativeQuantityFails(String text) {
        assertFails(text);
    }

    @Test
    void randomStringsNeverYieldAVerdict() {
        Random random = new Random(SEED);
        // Biased towards JSON-ish characters so the parser's JSON path is exercised, not only "no JSON".
        String alphabet = "{}{}\"\":,[]0123456789.-eE abcdefghijklmnopqrstuvwxyz"
                + "ABCDEFGHIJKLMNOPQRSTUVWXYZ\n\t\\";
        String[] fragments = {
                "\"action\"", "\"HOLD\"", "\"BUY\"", "\"SELL\"", "\"quantity\"", "\"confidence\"", ":", ",", "{", "}"};
        List<String> notThrown = new ArrayList<>();
        for (int i = 0; i < RANDOM_CASES; i++) {
            StringBuilder sb = new StringBuilder();
            int len = random.nextInt(80);
            for (int j = 0; j < len; j++) {
                if (random.nextInt(4) == 0) {
                    sb.append(fragments[random.nextInt(fragments.length)]);
                } else {
                    sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
                }
            }
            String text = sb.toString();
            try {
                ParsedVerdict p = parser.parse(text, "AAPL", NOW);
                notThrown.add("#" + i + " -> " + p.verdict().action() + ": " + text);
            } catch (DecisionFailedException expected) {
                // the only acceptable outcome
            } catch (RuntimeException other) {
                notThrown.add("#" + i + " -> " + other.getClass().getSimpleName() + ": " + text);
            }
        }
        assertEquals(List.of(), notThrown, "seed " + SEED + ": inputs that did not throw DecisionFailedException");
    }
}
