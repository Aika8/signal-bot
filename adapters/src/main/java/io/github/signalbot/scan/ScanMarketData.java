package io.github.signalbot.scan;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.github.signalbot.backtest.AlpacaAssetsMapper;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.market.AlpacaBarsMapper;
import io.github.signalbot.market.AlpacaBarsQuery;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;

/**
 * What the scan reads from Alpaca: the tradable listed symbols, the last completed session and daily bars. An answer
 * that cannot be read throws {@link SourceFailureException} (D-001).
 */
public class ScanMarketData {

    private static final String SOURCE = "alpaca";
    /** Calendar days searched for the last session; longer than any exchange closure. */
    private static final int SESSION_LOOKBACK_DAYS = 14;

    /**
     * Bars of one batch.
     *
     * @param bars    completed bars by symbol, oldest first; a symbol the source returned nothing for is absent
     * @param refused symbols with a bar that cannot be true ({@link DailyBar} refuses it), with the reason
     */
    public record Batch(Map<String, List<DailyBar>> bars, Map<String, String> refused) {
    }

    private final ScanAlpacaRequests requests;
    private final AlpacaAssetsMapper assetsMapper = new AlpacaAssetsMapper();
    private final AlpacaBarsMapper barsMapper = new AlpacaBarsMapper();

    public ScanMarketData(ScanAlpacaRequests requests) {
        this.requests = requests;
    }

    /** Active, tradable symbols on an exchange (no OTC), sorted. */
    public SortedSet<String> tradableSymbols() {
        return assetsMapper.toSymbols(requests.assets());
    }

    /**
     * The last trading day before {@code today}, from the exchange calendar, so a holiday is not mistaken for missing
     * data. Today never counts, as everywhere in the service: its bar may still be open.
     */
    public LocalDate lastCompletedSession(LocalDate today) {
        JsonNode days = requests.calendar(today.minusDays(SESSION_LOOKBACK_DAYS), today.minusDays(1));
        if (days == null || !days.isArray()) {
            throw new SourceFailureException(SOURCE, "calendar response is not a JSON array");
        }
        LocalDate last = null;
        for (JsonNode day : days) {
            LocalDate date;
            try {
                date = LocalDate.parse(day.path("date").asText());
            } catch (DateTimeParseException e) {
                throw new SourceFailureException(SOURCE, "calendar day has no valid 'date': " + day, e);
            }
            if (date.isBefore(today) && (last == null || date.isAfter(last))) {
                last = date;
            }
        }
        if (last == null) {
            throw new SourceFailureException(SOURCE, "calendar has no trading day before " + today);
        }
        return last;
    }

    /**
     * Split-adjusted daily bars from {@code start} to the day before {@code today}, all pages.
     *
     * @param symbols 1 to {@value AlpacaBarsQuery#MAX_SYMBOLS} symbols
     */
    public Batch bars(List<String> symbols, LocalDate start, LocalDate today) {
        Set<String> requested = Set.copyOf(symbols);
        Map<String, List<DailyBar>> bars = new HashMap<>();
        Map<String, String> refused = new HashMap<>();
        Set<String> tokens = new HashSet<>();
        String token = null;
        do {
            JsonNode body = requests.bars(AlpacaBarsQuery.multi(symbols, start, AlpacaBarsQuery.ADJUSTMENT, token));
            if (body == null || !body.isObject()) {
                throw new SourceFailureException(SOURCE, "multi-symbol bars body is missing or not an object");
            }
            JsonNode bySymbol = body.path("bars");
            if (!bySymbol.isObject() && !bySymbol.isMissingNode() && !bySymbol.isNull()) {
                throw new SourceFailureException(SOURCE, "'bars' of a multi-symbol answer is not an object");
            }
            for (Map.Entry<String, JsonNode> entry : bySymbol.properties()) {
                String symbol = entry.getKey();
                if (!requested.contains(symbol)) {
                    throw new SourceFailureException(SOURCE, "bars for '" + symbol + "', which was not requested");
                }
                addPage(symbol, entry.getValue(), today, bars, refused);
            }
            token = nextToken(body.path("next_page_token"));
            if (token != null && !tokens.add(token)) {
                throw new SourceFailureException(SOURCE, "next_page_token repeats: " + token);
            }
        } while (token != null);
        bars.keySet().removeAll(refused.keySet());
        bars.values().removeIf(List::isEmpty);
        bars.values().forEach(list -> list.sort(Comparator.comparing(DailyBar::date)));
        return new Batch(bars, refused);
    }

    private void addPage(String symbol, JsonNode page, LocalDate today, Map<String, List<DailyBar>> bars,
                         Map<String, String> refused) {
        List<DailyBar> mapped;
        try {
            mapped = barsMapper.toBars(symbol, JsonNodeFactory.instance.objectNode().set("bars", page));
        } catch (SourceFailureException e) {
            if (!(e.getCause() instanceof IllegalArgumentException)) {
                throw e;   // a malformed field, not a bar DailyBar refuses
            }
            refused.putIfAbsent(symbol, "unusable bar: " + e.getCause().getMessage());
            return;
        }
        List<DailyBar> all = bars.computeIfAbsent(symbol, s -> new ArrayList<>());
        for (DailyBar bar : mapped) {
            if (bar.date().isBefore(today)) {
                all.add(bar);
            }
        }
    }

    private static String nextToken(JsonNode next) {
        if (next.isMissingNode() || next.isNull()) {
            return null;
        }
        if (!next.isTextual() || next.asText().isEmpty()) {
            throw new SourceFailureException(SOURCE, "next_page_token is not a token: " + next);
        }
        return next.asText();
    }
}
