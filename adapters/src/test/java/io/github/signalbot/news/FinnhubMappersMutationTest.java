package io.github.signalbot.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kills the mutants of {@link FinnhubNewsMapper} and {@link FinnhubEarningsMapper} that the other Finnhub tests
 * let survive (SB-705, see {@code docs/backlog/reports/SB-705.md}).
 */
class FinnhubMappersMutationTest {

    private final ObjectMapper om = new ObjectMapper();
    private final FinnhubNewsMapper news = new FinnhubNewsMapper();
    private final FinnhubEarningsMapper earnings = new FinnhubEarningsMapper();

    private JsonNode json(String s) throws Exception {
        return om.readTree(s);
    }

    // --- empty body: reported as an empty body, not as a wrong shape ---

    @Test
    void newsJsonNullBodyIsReportedAsEmptyBody() throws Exception {
        JsonNode body = json("null");
        var e = assertThrows(SourceFailureException.class, () -> news.toNewsItems("AAPL", body, Instant.EPOCH));
        assertTrue(e.getMessage().contains("empty response body for AAPL"), e.getMessage());
    }

    @Test
    void newsMissingBodyIsReportedAsEmptyBody() {
        var e = assertThrows(SourceFailureException.class,
                () -> news.toNewsItems("AAPL", MissingNode.getInstance(), Instant.EPOCH));
        assertTrue(e.getMessage().contains("empty response body for AAPL"), e.getMessage());
    }

    @Test
    void earningsJsonNullBodyIsReportedAsEmptyBody() throws Exception {
        JsonNode body = json("null");
        var e = assertThrows(SourceFailureException.class, () -> earnings.toEvents("AAPL", body));
        assertTrue(e.getMessage().contains("empty response body for AAPL"), e.getMessage());
    }

    @Test
    void earningsMissingBodyIsReportedAsEmptyBody() {
        var e = assertThrows(SourceFailureException.class,
                () -> earnings.toEvents("AAPL", MissingNode.getInstance()));
        assertTrue(e.getMessage().contains("empty response body for AAPL"), e.getMessage());
    }

    // --- news: datetime must be a JSON number ---

    @Test
    void newsDatetimeAsNumericStringIsRejected() throws Exception {
        JsonNode body = json("[{\"datetime\":\"1760000000\",\"headline\":\"h\"}]");
        var e = assertThrows(SourceFailureException.class, () -> news.toNewsItems("AAPL", body, Instant.EPOCH));
        assertEquals(FinnhubNewsMapper.SOURCE, e.source());
    }

    // --- news: JSON null text fields become empty strings, not "null" ---

    @Test
    void newsNullTextFieldsBecomeEmptyStrings() throws Exception {
        JsonNode body = json("[{\"datetime\":1760000000,\"headline\":null,\"source\":null,\"url\":null}]");
        List<NewsItem> items = news.toNewsItems("AAPL", body, Instant.EPOCH);
        assertEquals(List.of(new NewsItem("AAPL", "", "", Instant.ofEpochSecond(1_760_000_000L), "")), items);
    }

    // --- error messages quote the bad item, not the whole response ---

    @Test
    void badNewsItemMessageQuotesThatItem() throws Exception {
        String padding = "x".repeat(300);
        JsonNode body = json("[{\"datetime\":1760000000,\"headline\":\"" + padding + "\"},"
                + "{\"headline\":\"marker-bad-item\"}]");
        var e = assertThrows(SourceFailureException.class, () -> news.toNewsItems("AAPL", body, Instant.EPOCH));
        assertTrue(e.getMessage().contains("marker-bad-item"), e.getMessage());
        assertFalse(e.getMessage().contains(padding), e.getMessage());
    }

    @Test
    void badEarningsEntryMessageQuotesThatEntry() throws Exception {
        String padding = "x".repeat(300);
        JsonNode body = json("{\"earningsCalendar\":[{\"date\":\"2026-10-25\",\"note\":\"" + padding + "\"},"
                + "{\"date\":\"marker-bad-date\"}]}");
        var e = assertThrows(SourceFailureException.class, () -> earnings.toEvents("AAPL", body));
        assertTrue(e.getMessage().contains("marker-bad-date"), e.getMessage());
        assertFalse(e.getMessage().contains(padding), e.getMessage());
    }

    // --- abbreviate: 200 characters kept whole, longer cut to 200 plus "..." ---

    @Test
    void abbreviateKeepsExactly200Characters() {
        JsonNode node = TextNode.valueOf("a".repeat(198)); // toString adds the two quotes: 200 characters
        assertEquals(200, node.toString().length());
        assertEquals(node.toString(), FinnhubNewsMapper.abbreviate(node));
    }

    @Test
    void abbreviateCutsLongerTextTo200CharactersPlusEllipsis() {
        JsonNode node = TextNode.valueOf("a".repeat(199)); // 201 characters
        String s = node.toString();
        assertEquals(s.substring(0, 200) + "...", FinnhubNewsMapper.abbreviate(node));
    }
}
