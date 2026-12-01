package io.github.signalbot.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D-001 for the Finnhub mappers: a malformed body throws {@link SourceFailureException},
 * an empty list is "nothing". Cases already in {@link FinnhubMapperTest} are not repeated.
 */
class FinnhubMalformedTest {

    private final ObjectMapper om = new ObjectMapper();
    private final FinnhubNewsMapper news = new FinnhubNewsMapper();
    private final FinnhubEarningsMapper earnings = new FinnhubEarningsMapper();

    private JsonNode json(String s) throws Exception {
        return om.readTree(s);
    }

    // --- news: body shape ---

    @Test
    void newsMissingNodeBodyThrows() {
        var e = assertThrows(SourceFailureException.class,
                () -> news.toNewsItems("AAPL", MissingNode.getInstance(), Instant.EPOCH));
        assertEquals(FinnhubNewsMapper.SOURCE, e.source());
    }

    @Test
    void newsJsonNullBodyThrows() throws Exception {
        JsonNode body = json("null");
        assertThrows(SourceFailureException.class, () -> news.toNewsItems("AAPL", body, Instant.EPOCH));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"items\":[]}", "\"[]\"", "42", "true"})
    void newsNonArrayBodyThrows(String body) throws Exception {
        JsonNode node = json(body);
        var e = assertThrows(SourceFailureException.class, () -> news.toNewsItems("AAPL", node, Instant.EPOCH));
        assertEquals(FinnhubNewsMapper.SOURCE, e.source());
    }

    // --- news: datetime ---

    @ParameterizedTest
    @ValueSource(strings = {
            "[{\"datetime\":null,\"headline\":\"h\"}]",
            "[{\"datetime\":\"yesterday\",\"headline\":\"h\"}]",
            "[{\"datetime\":0,\"headline\":\"h\"}]",
            "[{\"datetime\":-5,\"headline\":\"h\"}]",
            "[{\"datetime\":{},\"headline\":\"h\"}]",
            "[{\"datetime\":[1760000000],\"headline\":\"h\"}]"
    })
    void newsItemWithoutValidDatetimeThrows(String body) throws Exception {
        JsonNode node = json(body);
        var e = assertThrows(SourceFailureException.class, () -> news.toNewsItems("AAPL", node, Instant.EPOCH));
        assertEquals(FinnhubNewsMapper.SOURCE, e.source());
    }

    @Test
    void oneBadNewsItemFailsTheWholeResponse() throws Exception {
        JsonNode node = json("[{\"datetime\":1760000000,\"headline\":\"ok\"},{\"headline\":\"no time\"}]");
        assertThrows(SourceFailureException.class, () -> news.toNewsItems("AAPL", node, Instant.EPOCH));
    }

    @Test
    void badNewsItemThrowsEvenWhenOtherItemsAreBeforeSince() throws Exception {
        JsonNode node = json("[{\"datetime\":1,\"headline\":\"old\"},{\"headline\":\"no time\"}]");
        assertThrows(SourceFailureException.class,
                () -> news.toNewsItems("AAPL", node, Instant.ofEpochSecond(1_760_000_000L)));
    }

    @Test
    void newsEmptyListIsEmptyList() throws Exception {
        assertTrue(news.toNewsItems("AAPL", json("[]"), Instant.ofEpochSecond(1_760_000_000L)).isEmpty());
    }

    // --- earnings: body shape ---

    @Test
    void earningsMissingNodeBodyThrows() {
        var e = assertThrows(SourceFailureException.class,
                () -> earnings.toEvents("AAPL", MissingNode.getInstance()));
        assertEquals(FinnhubEarningsMapper.SOURCE, e.source());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "null",
            "[]",
            "[{\"date\":\"2026-10-25\"}]",
            "{\"earningsCalendar\":{}}",
            "{\"earningsCalendar\":{\"date\":\"2026-10-25\"}}",
            "{\"earningsCalendar\":null}",
            "{\"earningsCalendar\":\"[]\"}",
            "{\"error\":\"API limit reached\"}"
    })
    void earningsObjectOrNonListWhereListExpectedThrows(String body) throws Exception {
        JsonNode node = json(body);
        var e = assertThrows(SourceFailureException.class, () -> earnings.toEvents("AAPL", node));
        assertEquals(FinnhubEarningsMapper.SOURCE, e.source());
    }

    // --- earnings: date ---

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"earningsCalendar\":[{\"symbol\":\"AAPL\"}]}",
            "{\"earningsCalendar\":[{\"date\":null}]}",
            "{\"earningsCalendar\":[{\"date\":\"tomorrow\"}]}",
            "{\"earningsCalendar\":[{\"date\":\"2026-02-30\"}]}",
            "{\"earningsCalendar\":[{\"date\":\"2026-13-01\"}]}",
            "{\"earningsCalendar\":[{\"date\":\"25.10.2026\"}]}",
            "{\"earningsCalendar\":[{\"date\":\"2026-10-25T00:00:00Z\"}]}",
            "{\"earningsCalendar\":[{\"date\":20261025}]}",
            "{\"earningsCalendar\":[{\"date\":\"2026-10-25\"},{\"date\":\"bad\"}]}"
    })
    void earningsEntryWithBadDateThrows(String body) throws Exception {
        JsonNode node = json(body);
        var e = assertThrows(SourceFailureException.class, () -> earnings.toEvents("AAPL", node));
        assertEquals(FinnhubEarningsMapper.SOURCE, e.source());
    }

    @Test
    void earningsEmptyListIsEmptyList() throws Exception {
        assertTrue(earnings.toEvents("AAPL", json("{\"earningsCalendar\":[]}")).isEmpty());
    }
}
