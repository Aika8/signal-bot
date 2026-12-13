package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.SourceFailureException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * Maps an Alpaca {@code /v2/stocks/{symbol}/snapshot} response to a {@link PriceSnapshot}. Pure.
 *
 * <p>D-001: a snapshot without a usable last trade is a failed source, never a price of zero at "now". A missing or
 * non-numeric {@code latestTrade.p}, a price that is not positive, or a missing or unparsable {@code latestTrade.t}
 * throws {@link SourceFailureException} with source {@code alpaca}. A missing {@code prevDailyBar.c} gives
 * {@code priorClose = null} (the prompt prints what it gets); a present but malformed one throws.
 */
@Component
public class AlpacaSnapshotMapper {

    private static final String SOURCE = "alpaca";

    public PriceSnapshot toSnapshot(String symbol, JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new SourceFailureException(SOURCE, "snapshot for " + symbol + " is not a JSON object");
        }
        JsonNode trade = root.path("latestTrade");
        BigDecimal last = price(symbol, "latestTrade.p", trade.path("p"));
        if (last == null) {
            throw new SourceFailureException(SOURCE, "snapshot for " + symbol + " has no latestTrade.p");
        }
        BigDecimal priorClose = price(symbol, "prevDailyBar.c", root.path("prevDailyBar").path("c"));
        return new PriceSnapshot(symbol, last, priorClose, timestamp(symbol, trade.path("t")));
    }

    /** Null when the field is absent or JSON {@code null}; throws when present but not a positive number. */
    private static BigDecimal price(String symbol, String field, JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isNumber() && !node.isTextual()) {
            throw new SourceFailureException(SOURCE, field + " for " + symbol + " is not a number: " + node);
        }
        String text = node.asText("").trim();
        if (text.isEmpty()) {
            return null;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new SourceFailureException(SOURCE, field + " for " + symbol + " is not a number: " + text, e);
        }
        if (value.signum() <= 0) {
            throw new SourceFailureException(SOURCE, field + " for " + symbol + " is not positive: " + text);
        }
        return value;
    }

    private static Instant timestamp(String symbol, JsonNode node) {
        String text = node.isTextual() ? node.asText().trim() : "";
        if (text.isEmpty()) {
            throw new SourceFailureException(SOURCE, "snapshot for " + symbol + " has no latestTrade.t");
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw new SourceFailureException(SOURCE, "latestTrade.t for " + symbol + " is not ISO-8601: " + text, e);
        }
    }
}
