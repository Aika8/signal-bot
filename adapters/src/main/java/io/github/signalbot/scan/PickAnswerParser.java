package io.github.signalbot.scan;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.application.scan.PickAnswer;
import io.github.signalbot.decision.UntrustedText;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Reads the review's JSON. Strict about the shape; what the picks may be is {@code PickRules}' business. Pure. */
final class PickAnswerParser {

    /** The text is not the JSON object that was asked for. */
    static class UnreadableAnswerException extends RuntimeException {
        UnreadableAnswerException(String message) {
            super(message);
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PickAnswerParser() {
    }

    static PickAnswer parse(String text) {
        int start = text == null ? -1 : text.indexOf('{');
        int end = text == null ? -1 : text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new UnreadableAnswerException("the answer has no JSON object");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(text.substring(start, end + 1));
        } catch (JsonProcessingException e) {
            throw new UnreadableAnswerException("the answer is not valid JSON");
        }
        if (!root.path("picks").isArray()) {
            throw new UnreadableAnswerException("the answer has no \"picks\" list");
        }
        List<PickAnswer.Pick> picks = new ArrayList<>();
        for (JsonNode node : root.path("picks")) {
            String replaces = symbol(node, "replaces");
            picks.add(new PickAnswer.Pick(required(node), replaces.isEmpty() ? null : replaces,
                    line(node, "reason"), line(node, "risk")));
        }
        List<PickAnswer.Rejected> rejected = new ArrayList<>();
        for (JsonNode node : root.path("rejected")) {
            rejected.add(new PickAnswer.Rejected(required(node), line(node, "reason")));
        }
        return new PickAnswer(picks, rejected);
    }

    private static String required(JsonNode node) {
        String symbol = symbol(node, "symbol");
        if (symbol.isEmpty()) {
            throw new UnreadableAnswerException("an entry has no \"symbol\"");
        }
        return symbol;
    }

    private static String symbol(JsonNode node, String field) {
        return UntrustedText.clean(node.path(field).asText("")).toUpperCase(Locale.ROOT)
                .replaceFirst("^NULL$", "");
    }

    private static String line(JsonNode node, String field) {
        return UntrustedText.clean(node.path(field).asText(""));
    }
}
