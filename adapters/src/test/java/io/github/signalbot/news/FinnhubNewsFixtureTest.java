package io.github.signalbot.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.NewsItem;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * {@link FinnhubNewsMapper} against a 10-item {@code /company-news} response written by hand from Finnhub's
 * documentation ({@code finnhub/company-news-aapl.json}). See {@code docs/backlog/reports/SB-307.md}.
 */
class FinnhubNewsFixtureTest {

    private static final Instant SINCE = Instant.ofEpochSecond(1_765_699_200L); // 2025-12-14T08:00:00Z

    private final ObjectMapper om = new ObjectMapper();
    private final FinnhubNewsMapper mapper = new FinnhubNewsMapper();

    private JsonNode fixture() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/finnhub/company-news-aapl.json")) {
            assertNotNull(in, "fixture missing");
            return om.readTree(in);
        }
    }

    private static NewsItem item(String headline, String source, long secondsAfterSince, int id) {
        return new NewsItem("AAPL", headline, source, SINCE.plusSeconds(secondsAfterSince),
                "https://finnhub.io/api/news?id=n" + id);
    }

    @Test
    void fixtureHasTenItemsInFinnhubFormat() throws IOException {
        JsonNode array = fixture();
        assertEquals(10, array.size());
        for (JsonNode node : array) {
            for (String field : List.of("category", "datetime", "headline", "id", "image", "related", "source",
                    "summary", "url")) {
                assertEquals(true, node.has(field), "missing '" + field + "' in " + node);
            }
        }
    }

    @Test
    void givesThePinnedItemsInResponseOrder() throws IOException {
        List<NewsItem> expected = List.of(
                item("Apple — “record” quarter; guidance in €/¥ ↑", "Reuters", 3600, 7001),
                item("日経: アップル、新製品を発表", "", 1800, 7002),
                item("Ünïcödé café résumé: Apple suppliers rally 📈", "Benzinga", 1200, 7003),
                item("Ünïcödé café résumé: Apple suppliers rally 📈", "Benzinga", 1200, 7003),
                item("Apple shares edge higher ahead of the open", "MarketWatch", 600, 7004),
                item("Аналитики повышают целевую цену Apple", "SeekingAlpha", 60, 7010),
                item("Apple announces dividend date", "Yahoo", 0, 7005));

        assertEquals(expected, mapper.toNewsItems("AAPL", fixture(), SINCE));
    }

    @Test
    void itemExactlyAtSinceIsKeptAndOneSecondBeforeIsDropped() throws IOException {
        List<NewsItem> items = mapper.toNewsItems("AAPL", fixture(), SINCE);
        assertEquals(SINCE, items.get(items.size() - 1).ts());
        assertEquals(1, items.stream().filter(i -> i.ts().equals(SINCE)).count());
        assertEquals(0, items.stream().filter(i -> i.ts().isBefore(SINCE)).count());

        List<NewsItem> oneSecondEarlier = mapper.toNewsItems("AAPL", fixture(), SINCE.minusSeconds(1));
        assertEquals(8, oneSecondEarlier.size());
        assertEquals(SINCE.minusSeconds(1), oneSecondEarlier.get(7).ts());
    }

    @Test
    void duplicateIdsAreKept() throws IOException {
        List<NewsItem> items = mapper.toNewsItems("AAPL", fixture(), SINCE);
        assertEquals(items.get(2), items.get(3));
        assertEquals(7, items.size());
    }

    @Test
    void emptySourceStaysEmpty() throws IOException {
        assertEquals("", mapper.toNewsItems("AAPL", fixture(), SINCE).get(1).source());
    }

    @Test
    void everythingIsKeptFromEpoch() throws IOException {
        assertEquals(10, mapper.toNewsItems("AAPL", fixture(), Instant.EPOCH).size());
    }
}
