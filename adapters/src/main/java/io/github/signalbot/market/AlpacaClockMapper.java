package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.signalbot.domain.port.SourceFailureException;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

/**
 * Maps an Alpaca {@code /v2/clock} response. Pure: no I/O, no clock of its own.
 * A missing, blank or malformed field throws {@link SourceFailureException} (D-001) —
 * a time is never invented.
 */
public class AlpacaClockMapper {

    static final String SOURCE = "alpaca/clock";

    public boolean isOpen(JsonNode root) {
        JsonNode node = object(root).get("is_open");
        if (node == null || !node.isBoolean()) {
            throw new SourceFailureException(SOURCE, "field 'is_open' is missing or not a boolean");
        }
        return node.booleanValue();
    }

    public Instant nextOpen(JsonNode root) {
        return instant(root, "next_open");
    }

    public Instant nextClose(JsonNode root) {
        return instant(root, "next_close");
    }

    private static Instant instant(JsonNode root, String field) {
        JsonNode node = object(root).get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new SourceFailureException(SOURCE, "field '" + field + "' is missing or blank");
        }
        try {
            return OffsetDateTime.parse(node.asText()).toInstant();
        } catch (DateTimeParseException e) {
            throw new SourceFailureException(SOURCE, "field '" + field + "' is not RFC 3339: " + node.asText(), e);
        }
    }

    private static JsonNode object(JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new SourceFailureException(SOURCE, "response is not a JSON object");
        }
        return root;
    }
}
