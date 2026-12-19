package io.github.signalbot.market;

import org.springframework.web.util.UriBuilder;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/**
 * The one place that builds an Alpaca daily-bars request: {@code /v2/stocks/{symbol}/bars?timeframe=1Day}
 * with a look-back {@code start}, {@code limit = count + 1}, {@code sort=desc}, {@code adjustment=split} and
 * {@code feed=sip}.
 *
 * <p>D-008: bars are split-adjusted (Alpaca's default is {@code raw}, which turns a split into a huge true range and
 * inflates ATR(14), the stop and the size for weeks); {@code feed=sip} is Alpaca's default, sent explicitly so a plan
 * change cannot silently switch to IEX. No {@code end} is sent: Alpaca's default end (15 minutes before now without
 * real-time SIP access) keeps a free-plan SIP request valid.
 *
 * <p>Without {@code start} Alpaca returns only today's bar. {@code today} is the New York date: a bar dated
 * {@code today} may be the still-open session, so callers pass {@link #today()} to
 * {@link AlpacaBarsMapper#completedBars} to drop it and keep the last {@code count} completed bars.
 *
 * @param symbol the ticker
 * @param count  completed bars wanted, positive
 * @param today  the session date in America/New_York
 */
public record AlpacaBarsQuery(String symbol, int count, LocalDate today) {

    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    /** D-008: split-adjusted, not dividend-adjusted. */
    public static final String ADJUSTMENT = "split";

    /** D-008: Alpaca's default feed, named explicitly. */
    public static final String FEED = "sip";

    /** D-010 §4: the unadjusted series, for price levels, volume in shares and share counts. */
    public static final String RAW_ADJUSTMENT = "raw";

    /** Most symbols in one multi-symbol request. */
    public static final int MAX_SYMBOLS = 100;

    /** Bars per page of a multi-symbol request (Alpaca's maximum; the limit counts bars across all symbols). */
    public static final int PAGE_LIMIT = 10_000;

    public AlpacaBarsQuery {
        if (count < 1) {
            throw new IllegalArgumentException("count must be positive: " + count);
        }
    }

    /** A query for the last {@code count} completed bars as of {@code clock}'s New York date. */
    public static AlpacaBarsQuery of(String symbol, int count, Clock clock) {
        return new AlpacaBarsQuery(symbol, count, LocalDate.now(clock.withZone(NEW_YORK)));
    }

    /** Calendar days back that surely hold {@code count} trading days (weekends, holidays). */
    public LocalDate start() {
        return today.minusDays(2L * count + 10);
    }

    /** The request URI on the Alpaca data client's base URL. */
    public URI uri(UriBuilder b) {
        return b.path("/v2/stocks/{s}/bars")
                .queryParam("timeframe", "1Day")
                .queryParam("start", start())
                .queryParam("limit", count + 1)
                .queryParam("sort", "desc")
                .queryParam("adjustment", ADJUSTMENT)
                .queryParam("feed", FEED)
                .build(symbol);
    }

    /** A multi-symbol request for daily bars since {@code start}; see {@link MultiSymbol}. */
    public static MultiSymbol multi(List<String> symbols, LocalDate start, String adjustment, String pageToken) {
        return new MultiSymbol(symbols, start, adjustment, pageToken);
    }

    /**
     * The multi-symbol form for the history loader (D-010 §6): {@code /v2/stocks/bars?symbols=A,B,…&timeframe=1Day}
     * with {@code start}, {@code limit} {@value #PAGE_LIMIT}, {@code sort=asc}, the given {@code adjustment}
     * ({@value #ADJUSTMENT} or {@value #RAW_ADJUSTMENT}), {@code feed=sip} and, after the first page, the
     * {@code page_token} of the previous answer. No {@code end}, for the reason given on {@link AlpacaBarsQuery}.
     *
     * @param symbols    1 to {@value #MAX_SYMBOLS} tickers
     * @param start      first date wanted, inclusive
     * @param adjustment {@value #ADJUSTMENT} or {@value #RAW_ADJUSTMENT}
     * @param pageToken  the previous page's {@code next_page_token}, or {@code null} for the first page
     */
    public record MultiSymbol(List<String> symbols, LocalDate start, String adjustment, String pageToken) {

        public MultiSymbol {
            symbols = List.copyOf(symbols);
            Objects.requireNonNull(start, "start");
            if (symbols.isEmpty() || symbols.size() > MAX_SYMBOLS) {
                throw new IllegalArgumentException("1 to " + MAX_SYMBOLS + " symbols per request, got " + symbols.size());
            }
            if (!ADJUSTMENT.equals(adjustment) && !RAW_ADJUSTMENT.equals(adjustment)) {
                throw new IllegalArgumentException("adjustment must be split or raw: " + adjustment);
            }
        }

        /** The request URI on the Alpaca data client's base URL. */
        public URI uri(UriBuilder b) {
            b.path("/v2/stocks/bars")
                    .queryParam("symbols", String.join(",", symbols))
                    .queryParam("timeframe", "1Day")
                    .queryParam("start", start)
                    .queryParam("limit", PAGE_LIMIT)
                    .queryParam("sort", "asc")
                    .queryParam("adjustment", adjustment)
                    .queryParam("feed", FEED);
            if (pageToken == null) {
                return b.build();
            }
            // As a URI variable, so the token (base64: '+', '/', '=') is encoded strictly, not sent as a literal.
            return b.queryParam("page_token", "{pageToken}").build(pageToken);
        }
    }
}
