package io.github.signalbot.decision;

import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionFailedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A model number with a huge exponent is refused at parse time (D-001), before exact
 * BigDecimal arithmetic downstream can stall on it.
 */
class ClaudeVerdictParserExponentTest {

    private static final Instant NOW = Instant.parse("2026-10-23T15:00:00Z");

    private final ClaudeVerdictParser parser = new ClaudeVerdictParser();

    private static String buy(String quantity, String entry, String stop) {
        return "{\"action\":\"BUY\",\"quantity\":" + quantity + ",\"entry\":" + entry
                + ",\"stop\":" + stop + ",\"takeProfit\":120,\"confidence\":0.7}";
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "stop     | 3               | 100              | \"1e-100000000\"",
            "quantity | \"1e100000000\" | 100              | 95",
            "entry    | 3               | \"1E+400\"       | 95",
    })
    void hugeExponentIsRefusedQuickly(String field, String quantity, String entry, String stop) {
        String text = buy(quantity, entry, stop);
        DecisionFailedException e = assertTimeoutPreemptively(Duration.ofSeconds(1), () ->
                assertThrows(DecisionFailedException.class, () -> parser.parse(text, "AAPL", NOW)));
        assertTrue(e.getMessage().contains("'" + field + "'"), e.getMessage());
        assertTrue(e.getMessage().contains("out of range"), e.getMessage());
    }

    @Test
    void ordinaryNumbersParseAsBefore() {
        String text = "{\"action\":\"BUY\",\"quantity\":12,\"entry\":\"1.5E+2\",\"stop\":\"97.125\","
                + "\"takeProfit\":0.0001,\"confidence\":0.7}";
        Verdict v = parser.parse(text, "AAPL", NOW).verdict();
        assertEquals(0, new BigDecimal("12").compareTo(v.quantity()));
        assertEquals(0, new BigDecimal("150").compareTo(v.entry()));
        assertEquals(0, new BigDecimal("97.125").compareTo(v.stop()));
        assertEquals(0, new BigDecimal("0.0001").compareTo(v.takeProfit()));
    }
}
