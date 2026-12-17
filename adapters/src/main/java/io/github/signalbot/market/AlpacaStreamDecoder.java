package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.signalbot.domain.model.PriceTick;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Decodes an Alpaca stream frame (a JSON array of messages) into price ticks.
 * Only trade messages ({@code "T":"t"}) become ticks; control frames are ignored.
 *
 * <p>D-001 for a stream: a trade message that cannot be read (no symbol, no or non-numeric or non-positive
 * {@code p}, no or unparsable {@code t}) is dropped and logged at WARN once; it never becomes a tick and never
 * drops the other messages of its frame. There is no fallback to the current time.
 *
 * <p>An error frame ({@code "T":"error"}: auth failed, connection or symbol limit) means the stream will deliver
 * nothing; it is logged at ERROR with its code and message (such a frame carries no secret), and the other
 * messages of the frame are still decoded.
 */
@Component
public class AlpacaStreamDecoder {

    private static final Logger LOG = LoggerFactory.getLogger(AlpacaStreamDecoder.class);

    public List<PriceTick> decode(JsonNode frame) {
        if (frame == null || !frame.isArray()) {
            return List.of();
        }
        List<PriceTick> ticks = new ArrayList<>();
        for (JsonNode msg : frame) {
            String type = msg.path("T").asText("");
            if ("error".equals(type)) {
                LOG.error("Alpaca stream error {}: {}", msg.path("code").asText(""), msg.path("msg").asText(""));
                continue;
            }
            if (!"t".equals(type)) {
                continue;
            }
            String problem = problemOf(msg);
            if (problem != null) {
                LOG.warn("Alpaca stream: dropped trade message ({}): {}", problem, msg);
                continue;
            }
            ticks.add(new PriceTick(msg.get("S").asText(), new BigDecimal(msg.get("p").asText().trim()),
                    Instant.parse(msg.get("t").asText().trim())));
        }
        return ticks;
    }

    /** Why this trade message cannot become a tick, or {@code null} when it can. */
    private static String problemOf(JsonNode msg) {
        JsonNode s = msg.path("S");
        if (!s.isTextual() || s.asText().isBlank()) {
            return "no symbol";
        }
        JsonNode p = msg.path("p");
        if (!p.isNumber() && !p.isTextual()) {
            return "no numeric p";
        }
        try {
            if (new BigDecimal(p.asText("").trim()).signum() <= 0) {
                return "p not positive";
            }
        } catch (NumberFormatException e) {
            return "p not a number";
        }
        JsonNode t = msg.path("t");
        if (!t.isTextual() || t.asText().isBlank()) {
            return "no t";
        }
        try {
            Instant.parse(t.asText().trim());
        } catch (DateTimeParseException e) {
            return "t unparsable";
        }
        return null;
    }
}
