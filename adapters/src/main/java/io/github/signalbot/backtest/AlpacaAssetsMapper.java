package io.github.signalbot.backtest;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.signalbot.domain.port.SourceFailureException;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Maps an Alpaca {@code /v2/assets?status=active&asset_class=us_equity} response to the symbols the backtest may
 * trade (D-010: active, tradable {@code us_equity}, ETFs included as Alpaca lists them, OTC excluded). Pure: the
 * HTTP call is elsewhere.
 *
 * <p>A symbol is kept when its entry is {@code status=active}, {@code tradable=true} and its {@code exchange} is in
 * {@link #EXCHANGES}. An entry that cannot be read (not an object, or {@code symbol}, {@code status},
 * {@code tradable} or {@code exchange} missing or of the wrong type) throws {@link SourceFailureException}: errors
 * are not data (D-001).
 */
public final class AlpacaAssetsMapper {

    /**
     * The exchanges whose listings count as tradable US equities; anything else (notably {@code OTC}) is dropped.
     * Not checked against a live response: the names follow Alpaca's documented {@code exchange} values.
     */
    public static final Set<String> EXCHANGES = Set.of("NYSE", "NASDAQ", "ARCA", "NYSEARCA", "AMEX", "BATS");

    private static final String SOURCE = "alpaca";

    /** The kept symbols, sorted and without duplicates; empty when Alpaca listed none that qualify. */
    public SortedSet<String> toSymbols(JsonNode root) {
        if (root == null || !root.isArray()) {
            throw new SourceFailureException(SOURCE, "assets response is not a JSON array");
        }
        SortedSet<String> symbols = new TreeSet<>();
        for (int i = 0; i < root.size(); i++) {
            JsonNode asset = root.get(i);
            if (!asset.isObject()) {
                throw new SourceFailureException(SOURCE, "asset #" + i + " is not an object");
            }
            String symbol = text(asset, "symbol", i);
            String status = text(asset, "status", i);
            String exchange = text(asset, "exchange", i);
            JsonNode tradable = asset.get("tradable");
            if (tradable == null || !tradable.isBoolean()) {
                throw new SourceFailureException(SOURCE, "asset #" + i + " (" + symbol + ") has no boolean tradable");
            }
            if ("active".equals(status) && tradable.booleanValue() && EXCHANGES.contains(exchange)) {
                symbols.add(symbol);
            }
        }
        return Collections.unmodifiableSortedSet(symbols);
    }

    private static String text(JsonNode asset, String field, int index) {
        JsonNode node = asset.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new SourceFailureException(SOURCE, "asset #" + index + " has no " + field);
        }
        return node.asText();
    }
}
