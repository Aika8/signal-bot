package io.github.signalbot.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionFailedException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

/**
 * Parses Claude's response text into a verdict. Pure.
 *
 * <p>Strict: a missing response, text without a JSON object, invalid JSON, an
 * unknown or missing {@code action}, a missing {@code confidence}, a non-numeric
 * number, a number outside the bounds of scale ±12 and precision 30, or a BUY/SELL without a positive {@code quantity} throws
 * {@link DecisionFailedException}. It never substitutes a HOLD, so a real HOLD
 * stays distinguishable from "no usable answer".
 */
@Component
public class ClaudeVerdictParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TTL = Duration.ofMinutes(15);
    private static final int MAX_SCALE = 12;
    private static final int MAX_PRECISION = 30;

    public ParsedVerdict parse(String rawText, String symbol, Instant now) {
        if (rawText == null || rawText.isBlank()) {
            throw new DecisionFailedException("empty response from Claude");
        }
        int start = rawText.indexOf('{');
        int end = rawText.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new DecisionFailedException("no JSON object in response: " + abbreviate(rawText));
        }
        String json = rawText.substring(start, end + 1);
        JsonNode n;
        try {
            n = MAPPER.readTree(json);
        } catch (Exception e) {
            // Jackson's getMessage() appends a multi-line "[Source: REDACTED ...]" location; the operator
            // sees this text in Telegram, so show the parser's own reason and what Claude actually wrote.
            String reason = e instanceof JsonProcessingException jpe ? jpe.getOriginalMessage() : e.getMessage();
            throw new DecisionFailedException("invalid JSON in response: " + oneLine(reason)
                    + " — reply starts: " + abbreviate(json), e);
        }
        Action action = parseAction(n.path("action"));
        BigDecimal quantity = decimalOrNull(n, "quantity");
        if (action != Action.HOLD && (quantity == null || quantity.signum() <= 0)) {
            throw new DecisionFailedException(action + " without a positive 'quantity'");
        }
        JsonNode confidence = n.path("confidence");
        if (!confidence.isNumber()) {
            throw new DecisionFailedException("missing or non-numeric 'confidence'");
        }
        Verdict verdict = new Verdict(
                symbol,
                action,
                quantity == null ? BigDecimal.ZERO : quantity,
                decimalOrNull(n, "entry"),
                decimalOrNull(n, "stop"),
                decimalOrNull(n, "takeProfit"),
                clampConfidence(confidence.asDouble()),
                n.path("rationale").asText(""),
                now.plus(TTL));
        return new ParsedVerdict(verdict, n.path("whatChanged").asText(""));
    }

    private static Action parseAction(JsonNode node) {
        if (!node.isTextual()) {
            throw new DecisionFailedException("missing 'action'");
        }
        try {
            return Action.valueOf(node.asText().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new DecisionFailedException("unknown action '" + node.asText() + "'");
        }
    }

    private static BigDecimal decimalOrNull(JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        String t = node.asText("");
        if (t.isBlank()) {
            return null;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(t);
        } catch (NumberFormatException e) {
            throw new DecisionFailedException("'" + field + "' is not a number: " + t);
        }
        // Exact BigDecimal arithmetic downstream (StopPolicy, BuySizing) expands a huge scale
        // into millions of digits; a price or share count never needs more than these bounds.
        if (value.scale() > MAX_SCALE || value.scale() < -MAX_SCALE || value.precision() > MAX_PRECISION) {
            throw new DecisionFailedException("'" + field + "' is out of range: " + abbreviate(t));
        }
        return value;
    }

    private static double clampConfidence(double c) {
        return Math.max(0.0, Math.min(1.0, c));
    }

    /** One line, and without a nested Jackson location such as "(start marker at [Source: ...])". */
    private static String oneLine(String s) {
        if (s == null) {
            return "";
        }
        return s.replaceAll("\\R", " ")
                .replaceAll("\\s*\\([^()\\[]*\\[Source:[^\\]]*\\]\\)", "");
    }

    private static String abbreviate(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200) + "...";
    }
}
