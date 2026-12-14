package io.github.signalbot.edgar;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.port.SourceFailureException;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Ticker to CIK lookup built from SEC's {@code company_tickers.json}. Pure: it reads a saved
 * file's content, never the network.
 *
 * <p>The file is an object of entries {@code {"0": {"cik_str": 320193, "ticker": "AAA", "title": "…"}, …}}.
 * Tickers are matched case-insensitively; a CIK is returned as 10 digits, zero-padded
 * ({@code 0000320193}), the form EDGAR paths use. An empty object is "no companies".
 * A body that is not JSON or not an object, an entry without a ticker or with a {@code cik_str}
 * that is not a positive integer of at most 10 digits, or one ticker listed with two different
 * CIKs throws {@link SourceFailureException} (D-001). The same ticker listed twice with the same
 * CIK is kept once. An unknown ticker gives an empty result.
 */
public final class TickerCikMapper {

    static final String SOURCE = "edgar";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, String> cikByTicker;

    private TickerCikMapper(Map<String, String> cikByTicker) {
        this.cikByTicker = Map.copyOf(cikByTicker);
    }

    /** Parses the content of a {@code company_tickers.json} file. */
    public static TickerCikMapper fromJson(String json) {
        if (json == null || json.isBlank()) {
            throw new SourceFailureException(SOURCE, "empty company_tickers.json");
        }
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new SourceFailureException(SOURCE, "company_tickers.json is not valid JSON", e);
        }
        if (root == null || !root.isObject()) {
            throw new SourceFailureException(SOURCE, "company_tickers.json is not a JSON object");
        }
        Map<String, String> map = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> entries = root.fields();
        while (entries.hasNext()) {
            Map.Entry<String, JsonNode> entry = entries.next();
            String key = entry.getKey();
            JsonNode node = entry.getValue();
            if (!node.isObject()) {
                throw new SourceFailureException(SOURCE, "entry '" + key + "' is not an object");
            }
            String ticker = ticker(key, node);
            String cik = cik(key, node);
            String previous = map.putIfAbsent(ticker, cik);
            if (previous != null && !previous.equals(cik)) {
                throw new SourceFailureException(SOURCE,
                        "ticker " + ticker + " maps to two CIKs: " + previous + " and " + cik);
            }
        }
        return new TickerCikMapper(map);
    }

    /** The 10-digit zero-padded CIK of {@code ticker}, any case; empty when the file does not list it. */
    public Optional<String> cik(String ticker) {
        if (ticker == null || ticker.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(cikByTicker.get(normalise(ticker)));
    }

    /** Number of distinct tickers read. */
    public int size() {
        return cikByTicker.size();
    }

    private static String ticker(String key, JsonNode node) {
        JsonNode value = node.get("ticker");
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new SourceFailureException(SOURCE, "entry '" + key + "' has no 'ticker'");
        }
        return normalise(value.asText());
    }

    private static String cik(String key, JsonNode node) {
        JsonNode value = node.get("cik_str");
        String digits = value == null ? "" : value.isIntegralNumber() || value.isTextual() ? value.asText().trim() : "";
        if (!digits.matches("[0-9]{1,10}") || digits.chars().allMatch(c -> c == '0')) {
            throw new SourceFailureException(SOURCE,
                    "entry '" + key + "' has no valid 'cik_str': " + (value == null ? "missing" : value.toString()));
        }
        return "0".repeat(10 - digits.length()) + digits;
    }

    private static String normalise(String ticker) {
        return ticker.trim().toUpperCase(Locale.ROOT);
    }
}
