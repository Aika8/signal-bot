package io.github.signalbot.scan;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.news.FinnhubNewsMapper;
import io.github.signalbot.scan.Dossier.Earnings;
import io.github.signalbot.scan.Dossier.Headline;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * News and earnings of one stock for the review, at the scan's pace ({@link FinnhubPermits}) and without the live
 * path's circuit breaker, like {@link FinnhubProfileClient}.
 */
public class FinnhubDossierClient {

    static final String EARNINGS = "finnhub/calendar-earnings";
    static final String NEWS = "finnhub/company-news";

    private final RestClient finnhub;
    private final String token;
    private final RateLimiterRegistry limiters;
    private final FinnhubNewsMapper newsMapper;

    public FinnhubDossierClient(RestClient finnhub, String token, RateLimiterRegistry limiters,
                                FinnhubNewsMapper newsMapper) {
        this.finnhub = finnhub;
        this.token = token;
        this.limiters = limiters;
        this.newsMapper = newsMapper;
    }

    /** The newest {@code limit} headlines since {@code since}, newest first; the same headline counts once. */
    @RateLimiter(name = "finnhub-scan")
    @Retry(name = "finnhub")
    public List<Headline> news(String symbol, Instant since, Instant now, int limit) {
        JsonNode body = get(NEWS, "/company-news", symbol, LocalDate.ofInstant(since, ZoneOffset.UTC),
                LocalDate.ofInstant(now, ZoneOffset.UTC));
        List<Headline> all = new ArrayList<>();
        newsMapper.toNewsItems(symbol, body, since).stream()
                .filter(n -> !n.headline().isBlank())
                .sorted(Comparator.comparing(io.github.signalbot.domain.model.NewsItem::ts).reversed())
                .forEach(n -> {
                    if (all.stream().noneMatch(h -> h.text().equalsIgnoreCase(n.headline()))) {
                        all.add(new Headline(n.ts(), n.source(), n.headline()));
                    }
                });
        return List.copyOf(all.subList(0, Math.min(limit, all.size())));
    }

    /** Reports dated {@code from} to {@code to}, oldest first. */
    @RateLimiter(name = "finnhub-scan")
    @Retry(name = "finnhub")
    public List<Earnings> earnings(String symbol, LocalDate from, LocalDate to) {
        JsonNode array = get(EARNINGS, "/calendar/earnings", symbol, from, to).path("earningsCalendar");
        if (!array.isArray()) {
            throw new SourceFailureException(EARNINGS, "no 'earningsCalendar' list for " + symbol);
        }
        List<Earnings> reports = new ArrayList<>();
        for (JsonNode node : array) {
            LocalDate date;
            try {
                date = LocalDate.parse(node.path("date").asText(""));
            } catch (DateTimeParseException e) {
                throw new SourceFailureException(EARNINGS, "a report of " + symbol + " has no valid date", e);
            }
            reports.add(new Earnings(date, number(node, "epsActual"), number(node, "epsEstimate"),
                    number(node, "revenueActual"), number(node, "revenueEstimate")));
        }
        reports.sort(Comparator.comparing(Earnings::date));
        return List.copyOf(reports);
    }

    private JsonNode get(String source, String path, String symbol, LocalDate from, LocalDate to) {
        FinnhubPermits.await(limiters, source);
        JsonNode body = finnhub.get()
                .uri(b -> b.path(path).queryParam("symbol", symbol).queryParam("from", from).queryParam("to", to)
                        .build())
                .header("X-Finnhub-Token", token)   // not in the URL: an error message may carry the URL
                .retrieve()
                .body(JsonNode.class);
        if (body == null) {
            throw new SourceFailureException(source, "empty answer for " + symbol);
        }
        return body;
    }

    private static BigDecimal number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNumber() ? value.decimalValue() : null;
    }
}
