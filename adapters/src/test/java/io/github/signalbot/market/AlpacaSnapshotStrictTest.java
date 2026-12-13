package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** D-001 for {@link AlpacaSnapshotMapper}: a snapshot it cannot read is a failed source, never a zero price. */
class AlpacaSnapshotStrictTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TRADE_T = "\"t\":\"2026-10-23T19:59:58.912345678Z\"";
    private static final String PREV = "\"prevDailyBar\":{\"c\":148.91}";

    private final AlpacaSnapshotMapper mapper = new AlpacaSnapshotMapper();

    private PriceSnapshot map(String json) throws Exception {
        return mapper.toSnapshot("AAA", JSON.readTree(json));
    }

    private void assertAlpacaFailure(String json) throws Exception {
        JsonNode root = JSON.readTree(json);
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> mapper.toSnapshot("AAA", root));
        assertEquals("alpaca", e.source());
    }

    @Test
    void noLatestTradeIsAFailure() throws Exception {
        assertAlpacaFailure("{" + PREV + "}");
    }

    @Test
    void latestTradeWithoutPriceIsAFailure() throws Exception {
        assertAlpacaFailure("{\"latestTrade\":{" + TRADE_T + "}," + PREV + "}");
    }

    @Test
    void nullPriceIsAFailure() throws Exception {
        assertAlpacaFailure("{\"latestTrade\":{\"p\":null," + TRADE_T + "}," + PREV + "}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"abc\"", "\"\"", "true", "{}", "[]", "0", "-1.5"})
    void unusablePriceIsAFailure(String p) throws Exception {
        assertAlpacaFailure("{\"latestTrade\":{\"p\":" + p + "," + TRADE_T + "}," + PREV + "}");
    }

    @Test
    void numericPriceAsTextIsRead() throws Exception {
        PriceSnapshot s = map("{\"latestTrade\":{\"p\":\"151.37\"," + TRADE_T + "}," + PREV + "}");
        assertEquals(0, s.last().compareTo(new BigDecimal("151.37")));
    }

    @Test
    void missingTimestampIsAFailure() throws Exception {
        assertAlpacaFailure("{\"latestTrade\":{\"p\":151.37}," + PREV + "}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "\"yesterday\"", "\"2026-10-23 19:59:58\""})
    void unusableTimestampIsAFailure(String t) throws Exception {
        assertAlpacaFailure("{\"latestTrade\":{\"p\":151.37,\"t\":" + t + "}," + PREV + "}");
    }

    @Test
    void missingPrevDailyBarGivesNullPriorClose() throws Exception {
        PriceSnapshot s = map("{\"latestTrade\":{\"p\":151.37," + TRADE_T + "}}");
        assertNull(s.priorClose());
        assertEquals(0, s.last().compareTo(new BigDecimal("151.37")));
        assertEquals(Instant.parse("2026-10-23T19:59:58.912345678Z"), s.ts());
    }

    @Test
    void prevDailyBarWithoutCloseGivesNullPriorClose() throws Exception {
        assertNull(map("{\"latestTrade\":{\"p\":151.37," + TRADE_T + "},\"prevDailyBar\":{\"o\":147.0}}")
                .priorClose());
        assertNull(map("{\"latestTrade\":{\"p\":151.37," + TRADE_T + "},\"prevDailyBar\":null}").priorClose());
    }

    @Test
    void malformedPriorCloseIsAFailure() throws Exception {
        assertAlpacaFailure("{\"latestTrade\":{\"p\":151.37," + TRADE_T + "},\"prevDailyBar\":{\"c\":\"abc\"}}");
    }

    @Test
    void nonObjectBodyIsAFailure() throws Exception {
        assertAlpacaFailure("[]");
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> mapper.toSnapshot("AAA", null));
        assertEquals("alpaca", e.source());
    }
}
