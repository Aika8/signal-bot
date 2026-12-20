package io.github.signalbot.screen.backtest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.backtest.AlpacaAssetsMapper;
import io.github.signalbot.backtest.HistoryStore;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.market.AlpacaBarsMapper;
import io.github.signalbot.market.AlpacaBarsQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * Loads both price series of the whole tradable list into the {@link HistoryStore} (D-010 §6). Run by Aika with her
 * own Alpaca keys, never by an agent or a test (tests use a mock server).
 *
 * <p>It reads the assets list ({@link AlpacaAssetsMapper}), then, per chunk of {@value AlpacaBarsQuery#MAX_SYMBOLS}
 * symbols in sorted order, the multi-symbol daily bars ({@link AlpacaBarsQuery.MultiSymbol}) twice — split-adjusted
 * and raw — following {@code next_page_token} until it is absent. A chunk starts at the earliest last stored date
 * of its symbols (either series), or {@link #FIRST_DATE} for a symbol with nothing stored, so the 100-session rules
 * have history when training starts in 2016. Only bars newer than each series' last stored date are appended, and a
 * bar dated today (America/New_York) or later is dropped: it may be the still-open session. A symbol with nothing
 * new is not written at all.
 *
 * <p>A bar that {@link DailyBar} refuses, dated inside that window, skips that symbol for this run — neither series is
 * written — and the symbol is listed in {@link Summary#skipped()}; a refused bar outside the window (one the symbol
 * already has, re-fetched because another symbol of the chunk starts earlier) is ignored like any other old bar. A
 * symbol whose two series would not hold the same dates after the append is skipped and listed the same way, since
 * the price scale between them needs both on every day (D-010 §4). Anything else that is wrong with an answer throws
 * {@link SourceFailureException} (D-001); chunks already written stay written, so a rerun resumes.
 *
 * <p>A {@code @Component} of the {@code screen} package, so only the {@code screen} CLI context sees it. The HTTP
 * calls live in {@link AlpacaRequests}, a separate bean, so that its {@code @Retry(name = "alpaca")} goes through the
 * Spring proxy.
 */
@Component
public class HistoryLoader {

    /** First date loaded for a symbol with no stored bars (D-010 §6). */
    public static final LocalDate FIRST_DATE = LocalDate.of(2015, 1, 1);

    private static final String SOURCE = "alpaca";

    /**
     * What a load did.
     *
     * @param listed  symbols on the assets list
     * @param written symbols that got new bars
     * @param skipped symbols skipped because {@link HistoryStore#isStorable} refused the symbol, {@link DailyBar}
     *                refused one of their bars or their two series would not cover the same dates, with the reason
     */
    public record Summary(int listed, SortedSet<String> written, SortedMap<String, String> skipped) {
        public Summary {
            written = Collections.unmodifiableSortedSet(new TreeSet<>(written));
            skipped = Collections.unmodifiableSortedMap(new TreeMap<>(skipped));
        }
    }

    /** The two Alpaca calls of the loader; a bean of its own so that {@code @Retry} applies to each request. */
    @Component
    public static class AlpacaRequests {

        private final RestClient trading;
        private final RestClient data;

        public AlpacaRequests(RestClient alpacaTradingRestClient, RestClient alpacaDataRestClient) {
            this.trading = alpacaTradingRestClient;
            this.data = alpacaDataRestClient;
        }

        /** {@code GET /v2/assets?status=active&asset_class=us_equity} on the trading API. */
        @Retry(name = "alpaca")
        public JsonNode assets() {
            return trading.get()
                    .uri(b -> b.path("/v2/assets")
                            .queryParam("status", "active")
                            .queryParam("asset_class", "us_equity")
                            .build())
                    .retrieve()
                    .body(JsonNode.class);
        }

        /** One page of multi-symbol daily bars on the data API. */
        @Retry(name = "alpaca")
        public JsonNode bars(AlpacaBarsQuery.MultiSymbol query) {
            return data.get()
                    .uri(query::uri)
                    .retrieve()
                    .body(JsonNode.class);
        }
    }

    private final AlpacaRequests requests;
    private final Supplier<HistoryStore> store;
    private final Clock clock;
    private final AlpacaAssetsMapper assetsMapper = new AlpacaAssetsMapper();
    private final AlpacaBarsMapper barsMapper = new AlpacaBarsMapper();

    /** The store is opened at its default root on the first load, so wiring the CLI never touches it. */
    @Autowired
    public HistoryLoader(AlpacaRequests requests) {
        this(requests, HistoryStore::atDefaultRoot, Clock.systemUTC());
    }

    HistoryLoader(AlpacaRequests requests, Supplier<HistoryStore> store, Clock clock) {
        this.requests = Objects.requireNonNull(requests, "requests");
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Loads everything new for every listed symbol. */
    public Summary load() {
        HistoryStore history = store.get();
        LocalDate today = LocalDate.now(clock.withZone(AlpacaBarsQuery.NEW_YORK));
        List<String> symbols = List.copyOf(assetsMapper.toSymbols(requests.assets()));
        SortedSet<String> written = new TreeSet<>();
        SortedMap<String, String> skipped = new TreeMap<>();
        // AUTO-20261220-1: a symbol the store cannot name a file for is skipped before chunking, so no bars are
        // requested for it and the store never throws mid-load.
        List<String> storable = new ArrayList<>();
        for (String symbol : symbols) {
            if (HistoryStore.isStorable(symbol)) {
                storable.add(symbol);
            } else {
                skipped.put(symbol, "not a storable symbol");
            }
        }
        for (int from = 0; from < storable.size(); from += AlpacaBarsQuery.MAX_SYMBOLS) {
            List<String> chunk = storable.subList(from, Math.min(storable.size(), from + AlpacaBarsQuery.MAX_SYMBOLS));
            loadChunk(history, chunk, today, written, skipped);
        }
        return new Summary(symbols.size(), written, skipped);
    }

    private void loadChunk(HistoryStore history, List<String> chunk, LocalDate today,
                           SortedSet<String> written, SortedMap<String, String> skipped) {
        Map<String, Optional<LocalDate>> lastAdjusted = new HashMap<>();
        Map<String, Optional<LocalDate>> lastRaw = new HashMap<>();
        LocalDate start = null;
        for (String symbol : chunk) {
            Optional<LocalDate> adjusted = history.lastDate(symbol, HistoryStore.Series.ADJUSTED);
            Optional<LocalDate> raw = history.lastDate(symbol, HistoryStore.Series.RAW);
            lastAdjusted.put(symbol, adjusted);
            lastRaw.put(symbol, raw);
            LocalDate symbolStart = adjusted.isEmpty() || raw.isEmpty() ? FIRST_DATE
                    : (adjusted.get().isBefore(raw.get()) ? adjusted.get() : raw.get());
            if (start == null || symbolStart.isBefore(start)) {
                start = symbolStart;
            }
        }
        Map<String, String> refused = new HashMap<>();
        Map<String, List<DailyBar>> adjusted =
                fetch(chunk, start, AlpacaBarsQuery.ADJUSTMENT, today, lastAdjusted, refused);
        Map<String, List<DailyBar>> raw =
                fetch(chunk, start, AlpacaBarsQuery.RAW_ADJUSTMENT, today, lastRaw, refused);
        for (String symbol : chunk) {
            if (refused.containsKey(symbol)) {
                skipped.put(symbol, refused.get(symbol));
                continue;
            }
            List<DailyBar> newAdjusted = adjusted.getOrDefault(symbol, List.of());
            List<DailyBar> newRaw = raw.getOrDefault(symbol, List.of());
            if (newAdjusted.isEmpty() && newRaw.isEmpty()) {
                continue;
            }
            Optional<String> misaligned = misalignment(history, symbol,
                    lastAdjusted.get(symbol), lastRaw.get(symbol), newAdjusted, newRaw);
            if (misaligned.isPresent()) {
                skipped.put(symbol, misaligned.get());
                continue;
            }
            history.append(symbol, newAdjusted, newRaw);
            written.add(symbol);
        }
    }

    /**
     * Why the two series would not cover the same dates after appending, or empty when they would. Only dates after
     * a cutoff count — the earlier of the two stored last dates, none when either series is empty — so a symbol an
     * interrupted earlier run left with one series a few days ahead (append writes the files one after the other) is
     * not skipped forever: the shorter series catches up here. {@code PriceScale} needs both series on every day.
     */
    private static Optional<String> misalignment(HistoryStore history, String symbol,
                                                 Optional<LocalDate> lastAdjusted, Optional<LocalDate> lastRaw,
                                                 List<DailyBar> newAdjusted, List<DailyBar> newRaw) {
        Optional<LocalDate> cutoff = lastAdjusted.isEmpty() || lastRaw.isEmpty() ? Optional.empty()
                : Optional.of(lastAdjusted.get().isBefore(lastRaw.get()) ? lastAdjusted.get() : lastRaw.get());
        SortedSet<LocalDate> adjusted = datesAfter(history, symbol, HistoryStore.Series.ADJUSTED, cutoff, newAdjusted);
        SortedSet<LocalDate> raw = datesAfter(history, symbol, HistoryStore.Series.RAW, cutoff, newRaw);
        if (adjusted.equals(raw)) {
            return Optional.empty();
        }
        SortedSet<LocalDate> onlyAdjusted = new TreeSet<>(adjusted);
        onlyAdjusted.removeAll(raw);
        SortedSet<LocalDate> onlyRaw = new TreeSet<>(raw);
        onlyRaw.removeAll(adjusted);
        boolean adjustedFirst = onlyRaw.isEmpty()
                || (!onlyAdjusted.isEmpty() && onlyAdjusted.first().isBefore(onlyRaw.first()));
        return Optional.of(adjustedFirst
                ? "adjusted and raw differ: " + onlyAdjusted.first() + " only in adjusted"
                : "adjusted and raw differ: " + onlyRaw.first() + " only in raw");
    }

    /** Dates a series would hold after the cutoff once the new bars are appended. */
    private static SortedSet<LocalDate> datesAfter(HistoryStore history, String symbol, HistoryStore.Series series,
                                                   Optional<LocalDate> cutoff, List<DailyBar> added) {
        SortedSet<LocalDate> dates = new TreeSet<>();
        for (DailyBar bar : history.bars(symbol, series)) {
            if (cutoff.isEmpty() || bar.date().isAfter(cutoff.get())) {
                dates.add(bar.date());
            }
        }
        for (DailyBar bar : added) {
            dates.add(bar.date());
        }
        return dates;
    }

    /**
     * All pages of one series for a chunk: per symbol, the bars after its last stored date and before today. A
     * symbol with a bar {@link DailyBar} refuses, or with a zero price, inside that window goes into {@code refused}
     * instead.
     */
    private Map<String, List<DailyBar>> fetch(List<String> chunk, LocalDate start, String adjustment, LocalDate today,
                                              Map<String, Optional<LocalDate>> last, Map<String, String> refused) {
        Set<String> requested = new HashSet<>(chunk);
        Map<String, List<DailyBar>> result = new HashMap<>();
        Set<String> tokens = new HashSet<>();
        String token = null;
        do {
            JsonNode body = requests.bars(AlpacaBarsQuery.multi(chunk, start, adjustment, token));
            if (body == null || !body.isObject()) {
                throw new SourceFailureException(SOURCE, "multi-symbol bars body is missing or not an object");
            }
            JsonNode bars = body.path("bars");
            if (bars.isObject()) {
                for (Iterator<Map.Entry<String, JsonNode>> it = bars.fields(); it.hasNext(); ) {
                    Map.Entry<String, JsonNode> entry = it.next();
                    String symbol = entry.getKey();
                    if (!requested.contains(symbol)) {
                        throw new SourceFailureException(SOURCE, "bars for '" + symbol + "', which was not requested");
                    }
                    if (refused.containsKey(symbol)) {
                        continue;
                    }
                    JsonNode page = entry.getValue();
                    if (page.isMissingNode() || page.isNull()) {
                        continue;
                    }
                    if (!page.isArray()) {
                        throw new SourceFailureException(SOURCE, symbol + ": 'bars' is not an array");
                    }
                    Optional<LocalDate> after = last.get(symbol);
                    List<DailyBar> kept = new ArrayList<>();
                    String refusal = null;
                    for (JsonNode element : page) {
                        // Each bar is mapped on its own, so a refused bar the window drops anyway does not count.
                        ObjectNode single = JsonNodeFactory.instance.objectNode();
                        single.set("bars", JsonNodeFactory.instance.arrayNode().add(element));
                        DailyBar bar;
                        try {
                            bar = barsMapper.toBars(symbol, single).get(0);
                        } catch (SourceFailureException e) {
                            if (!(e.getCause() instanceof IllegalArgumentException)) {
                                throw e;   // a malformed field, not a bar DailyBar refuses (D-001)
                            }
                            if (inWindow(refusedDate(symbol, element), today, after)) {
                                refusal = adjustment + ": " + e.getMessage();
                                break;
                            }
                            continue;
                        }
                        if (inWindow(bar.date(), today, after)) {
                            String zero = zeroFields(bar);
                            if (zero != null) {
                                // AUTO-20261219-14: a zero price is a data error; the backtest cannot scale it.
                                refusal = adjustment + ": zero " + zero + " on " + bar.date();
                                break;
                            }
                            kept.add(bar);
                        }
                    }
                    if (refusal != null) {
                        refused.put(symbol, refusal);
                        result.remove(symbol);
                        continue;
                    }
                    List<DailyBar> all = result.computeIfAbsent(symbol, s -> new ArrayList<>());
                    all.addAll(kept);
                    all.sort(Comparator.comparing(DailyBar::date));
                }
            } else if (!bars.isMissingNode() && !bars.isNull()) {
                throw new SourceFailureException(SOURCE, "'bars' of a multi-symbol answer is not an object");
            }
            JsonNode next = body.path("next_page_token");
            if (next.isMissingNode() || next.isNull()) {
                token = null;
            } else if (!next.isTextual() || next.asText().isEmpty()) {
                throw new SourceFailureException(SOURCE, "next_page_token is not a token: " + next);
            } else {
                token = next.asText();
                if (!tokens.add(token)) {
                    throw new SourceFailureException(SOURCE, "next_page_token repeats: " + token);
                }
            }
        } while (token != null);
        return result;
    }

    /** The names of the bar's zero prices, comma-separated, or {@code null} if none is zero. Volume may be zero. */
    private static String zeroFields(DailyBar bar) {
        List<String> zero = new ArrayList<>();
        if (bar.open().signum() == 0) {
            zero.add("open");
        }
        if (bar.high().signum() == 0) {
            zero.add("high");
        }
        if (bar.low().signum() == 0) {
            zero.add("low");
        }
        if (bar.close().signum() == 0) {
            zero.add("close");
        }
        return zero.isEmpty() ? null : String.join(", ", zero);
    }

    /** Whether a bar dated {@code date} is kept: before today and after the series' last stored date. */
    private static boolean inWindow(LocalDate date, LocalDate today, Optional<LocalDate> after) {
        return date.isBefore(today) && (after.isEmpty() || date.isAfter(after.get()));
    }

    /**
     * The date of a bar {@link DailyBar} refused. {@link AlpacaBarsMapper} reads {@code t} before it builds the bar,
     * so here {@code t} is already known to be RFC 3339; it is read the same way (UTC date).
     */
    private static LocalDate refusedDate(String symbol, JsonNode bar) {
        try {
            return OffsetDateTime.parse(bar.path("t").asText()).atZoneSameInstant(ZoneOffset.UTC).toLocalDate();
        } catch (RuntimeException e) {
            throw new SourceFailureException(SOURCE, symbol + ": refused bar has no readable 't': " + bar, e);
        }
    }
}
