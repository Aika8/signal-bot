package io.github.signalbot.decision;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionFailedException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SB-704: kills the mutants of {@link ClaudeVerdictParser} that the other parser tests let survive
 * (docs/backlog/reports/SB-704.md).
 */
class ClaudeVerdictParserMutationTest {

    private static final Instant NOW = Instant.parse("2026-12-16T15:00:00Z");

    private final ClaudeVerdictParser parser = new ClaudeVerdictParser();

    private Verdict verdict(String text) {
        return parser.parse(text, "AAPL", NOW).verdict();
    }

    private DecisionFailedException failure(String text) {
        return assertThrows(DecisionFailedException.class, () -> parser.parse(text, "AAPL", NOW));
    }

    @Test
    void blankResponseIsReportedAsEmptyNotAsMissingJson() {
        assertTrue(failure("   ").getMessage().startsWith("empty response"), failure("   ").getMessage());
    }

    @Test
    void nestedObjectInsideTheReplyIsPartOfTheVerdict() {
        Verdict v = verdict("Answer: {\"action\":\"BUY\",\"quantity\":3,\"meta\":{\"src\":\"x\"},"
                + "\"confidence\":0.7} done");
        assertEquals(Action.BUY, v.action());
        assertEquals(0, new BigDecimal("3").compareTo(v.quantity()));
    }

    @Test
    void actionIsTrimmedAndCaseInsensitive() {
        assertEquals(Action.BUY, verdict("{\"action\":\" buy \",\"quantity\":1,\"confidence\":0.5}").action());
    }

    @Test
    void confidenceAsStringIsRefused() {
        assertTrue(failure("{\"action\":\"HOLD\",\"confidence\":\"0.7\"}").getMessage().contains("'confidence'"));
    }

    @Test
    void holdWithoutQuantityHasZeroQuantity() {
        assertEquals(BigDecimal.ZERO, verdict("{\"action\":\"HOLD\",\"confidence\":0.5}").quantity());
    }

    @Test
    void verdictCarriesRationaleWhatChangedAndFifteenMinuteExpiry() {
        ParsedVerdict p = parser.parse("{\"action\":\"HOLD\",\"confidence\":0.5,\"rationale\":\"flat\","
                + "\"whatChanged\":\"nothing new\"}", "AAPL", NOW);
        assertEquals("flat", p.verdict().rationale());
        assertEquals("nothing new", p.whatChanged());
        assertEquals(NOW.plus(Duration.ofMinutes(15)), p.verdict().expiresAt());
    }

    @Test
    void missingRationaleAndWhatChangedAreEmpty() {
        ParsedVerdict p = parser.parse("{\"action\":\"HOLD\",\"confidence\":0.5}", "AAPL", NOW);
        assertEquals("", p.verdict().rationale());
        assertEquals("", p.whatChanged());
    }

    @Test
    void nullOrBlankPriceFieldIsAbsent() {
        Verdict v = verdict("{\"action\":\"BUY\",\"quantity\":2,\"entry\":null,\"stop\":\"\",\"confidence\":0.7}");
        assertNull(v.entry());
        assertNull(v.stop());
        assertNull(v.takeProfit());
    }

    @Test
    void numbersExactlyAtTheScaleAndPrecisionBoundsAreAccepted() {
        Verdict v = verdict("{\"action\":\"BUY\",\"quantity\":2,\"entry\":\"123456789012345678.123456789012\","
                + "\"stop\":\"0.000000000001\",\"takeProfit\":\"1E+12\",\"confidence\":0.7}");
        assertEquals(new BigDecimal("123456789012345678.123456789012"), v.entry());
        assertEquals(new BigDecimal("0.000000000001"), v.stop());
        assertEquals(new BigDecimal("1E+12"), v.takeProfit());
    }

    @Test
    void numbersJustPastTheBoundsAreRefused() {
        assertTrue(failure("{\"action\":\"BUY\",\"quantity\":2,\"stop\":\"0.0000000000001\",\"confidence\":0.7}")
                .getMessage().contains("out of range"));
        assertTrue(failure("{\"action\":\"BUY\",\"quantity\":2,\"entry\":\"1E+13\",\"confidence\":0.7}")
                .getMessage().contains("out of range"));
        assertTrue(failure("{\"action\":\"BUY\",\"quantity\":2,"
                + "\"entry\":\"1234567890123456789.123456789012\",\"confidence\":0.7}")
                .getMessage().contains("out of range"));
    }

    @Test
    void negativeConfidenceIsClampedToZero() {
        assertEquals(0.0, verdict("{\"action\":\"HOLD\",\"confidence\":-0.5}").confidence());
    }

    @Test
    void nonTextActionIsReportedAsMissing() {
        assertTrue(failure("{\"action\":1,\"confidence\":0.5}").getMessage().contains("missing 'action'"));
    }

    @Test
    void longProseWithoutJsonIsCutAtTwoHundredCharacters() {
        String prose = "x".repeat(250);
        String m = failure(prose).getMessage();
        assertTrue(m.endsWith(": " + "x".repeat(200) + "..."), m);
    }
}
