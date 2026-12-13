package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.PriceSnapshot;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Pins {@link AlpacaSnapshotMapper} on a full {@code /v2/stocks/{symbol}/snapshot} response (synthetic values,
 * real shape: latestTrade, latestQuote, minuteBar, dailyBar, prevDailyBar). Snapshots with missing fields are
 * described in {@code docs/backlog/reports/SB-301.md} and fixed by SB-302.
 */
class AlpacaSnapshotFixtureTest {

    private final AlpacaSnapshotMapper mapper = new AlpacaSnapshotMapper();

    private PriceSnapshot mapFull() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/alpaca/snapshot-full.json")) {
            assertNotNull(in, "fixture /alpaca/snapshot-full.json missing");
            JsonNode root = new ObjectMapper().readTree(in);
            return mapper.toSnapshot("AAA", root);
        }
    }

    @Test
    void lastIsTheLatestTradePrice() throws Exception {
        PriceSnapshot s = mapFull();
        // not the quote (151.33 / 151.40), not the minute or daily bar close (151.36)
        assertEquals(0, s.last().compareTo(new BigDecimal("151.37")), "last was " + s.last());
    }

    @Test
    void priorCloseIsThePreviousDailyBarClose() throws Exception {
        PriceSnapshot s = mapFull();
        // not today's dailyBar close (151.36)
        assertEquals(0, s.priorClose().compareTo(new BigDecimal("148.91")), "priorClose was " + s.priorClose());
    }

    @Test
    void timestampIsTheLatestTradeTimeWithNanoseconds() throws Exception {
        PriceSnapshot s = mapFull();
        assertEquals(Instant.parse("2026-10-23T19:59:58.912345678Z"), s.ts());
    }

    @Test
    void symbolIsTheRequestedOne() throws Exception {
        assertEquals("AAA", mapFull().symbol());
    }
}
