package io.github.signalbot.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.EarningsEvent;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A synthetic {@code /calendar/earnings} response in the shape of Finnhub's documentation
 * (date, epsActual, epsEstimate, hour, quarter, revenueActual, revenueEstimate, symbol, year),
 * run through {@link FinnhubEarningsMapper}.
 */
class FinnhubEarningsFixtureTest {

    private static final String FIXTURE = "/finnhub/calendar-earnings.json";
    private static final String FIXTURE_DATE_WITH_TIME = "/finnhub/calendar-earnings-date-with-time.json";

    private final ObjectMapper om = new ObjectMapper();
    private final FinnhubEarningsMapper mapper = new FinnhubEarningsMapper();

    private JsonNode load(String resource) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertNotNull(in, "missing fixture " + resource);
            return om.readTree(in);
        }
    }

    @Test
    void fixtureCoversHourVariantsNullEstimatesAndExtraFields() throws Exception {
        JsonNode calendar = load(FIXTURE).path("earningsCalendar");
        assertTrue(calendar.isArray());
        List<String> hours = new ArrayList<>();
        boolean nullEstimate = false;
        boolean nullActual = false;
        boolean extraField = false;
        List<String> documented = List.of("date", "epsActual", "epsEstimate", "hour", "quarter",
                "revenueActual", "revenueEstimate", "symbol", "year");
        for (JsonNode entry : calendar) {
            for (String field : documented) {
                assertTrue(entry.has(field), "entry lacks documented field " + field + ": " + entry);
            }
            hours.add(entry.get("hour").asText());
            nullEstimate |= entry.get("epsEstimate").isNull() && entry.get("revenueEstimate").isNull();
            nullActual |= entry.get("epsActual").isNull();
            var names = entry.fieldNames();
            while (names.hasNext()) {
                extraField |= !documented.contains(names.next());
            }
        }
        assertEquals(List.of("amc", "bmo", ""), hours);
        assertTrue(nullEstimate, "fixture needs an entry with null estimates");
        assertTrue(nullActual, "fixture needs an entry with null actuals");
        assertTrue(extraField, "fixture needs an entry with an undocumented field");
    }

    @Test
    void mapsOneEventPerEntryWithItsDate() throws Exception {
        List<EarningsEvent> events = mapper.toEvents("AAPL", load(FIXTURE));
        assertEquals(List.of(
                new EarningsEvent("AAPL", LocalDate.of(2026, 10, 29)),
                new EarningsEvent("AAPL", LocalDate.of(2027, 1, 28)),
                new EarningsEvent("AAPL", LocalDate.of(2027, 4, 30))), events);
    }

    @Test
    void hourDoesNotShiftTheDate() throws Exception {
        // "amc" (after market close) and "bmo" (before market open) are not applied: the event keeps the calendar date.
        List<EarningsEvent> events = mapper.toEvents("AAPL", load(FIXTURE));
        assertEquals(LocalDate.of(2026, 10, 29), events.get(0).date());
        assertEquals(LocalDate.of(2027, 1, 28), events.get(1).date());
    }

    @Test
    void dateWithTimePartIsRejectedAsSourceFailure() throws Exception {
        // Pinned as the mapper behaves today: LocalDate.parse accepts only yyyy-MM-dd, so
        // "2026-12-03 16:00:00" is "no valid date" and the whole response fails (D-001), not a skipped entry.
        JsonNode root = load(FIXTURE_DATE_WITH_TIME);
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> mapper.toEvents("AAPL", root));
        assertEquals(FinnhubEarningsMapper.SOURCE, e.source());
        assertTrue(e.getMessage().contains("2026-12-03 16:00:00"), e.getMessage());
        assertInstanceOf(DateTimeParseException.class, e.getCause());
    }
}
