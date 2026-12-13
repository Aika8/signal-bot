package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.PriceTick;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link AlpacaStreamDecoder} against frames in Alpaca's v2 stream format, written by hand from the
 * documentation ({@code alpaca/stream-frames.json}). Only well-formed frames are here; a trade without
 * {@code t} or with a non-numeric {@code p} is left to SB-304.
 */
class AlpacaStreamFixtureTest {

    private final ObjectMapper om = new ObjectMapper();
    private final AlpacaStreamDecoder decoder = new AlpacaStreamDecoder();

    private List<JsonNode> frames() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/alpaca/stream-frames.json")) {
            assertNotNull(in, "fixture alpaca/stream-frames.json missing");
            JsonNode root = om.readTree(in);
            List<JsonNode> out = new ArrayList<>();
            root.forEach(out::add);
            return out;
        }
    }

    private static PriceTick tick(String symbol, String price, String ts) {
        return new PriceTick(symbol, new BigDecimal(price), Instant.parse(ts));
    }

    private static void assertTicks(List<PriceTick> expected, List<PriceTick> actual) {
        assertEquals(expected.size(), actual.size(), "tick count: " + actual);
        for (int i = 0; i < expected.size(); i++) {
            PriceTick e = expected.get(i);
            PriceTick a = actual.get(i);
            assertEquals(e.symbol(), a.symbol(), "symbol at " + i);
            assertEquals(0, e.price().compareTo(a.price()), "price at " + i + ": " + a.price());
            assertEquals(e.ts(), a.ts(), "ts at " + i);
        }
    }

    @Test
    void wholeFixtureGivesTicksOnlyForTradesInFrameOrder() throws Exception {
        List<PriceTick> all = new ArrayList<>();
        for (JsonNode frame : frames()) {
            all.addAll(decoder.decode(frame));
        }
        assertTicks(List.of(
                tick("AAPL", "126.55", "2021-02-22T15:51:44.208Z"),
                tick("MSFT", "234.51", "2021-02-22T15:51:46.120456789Z"),
                tick("AAPL", "126.6", "2021-02-22T15:51:47Z"),
                tick("AAPL", "126.7", "2021-02-22T15:51:49.5Z"),
                tick("MSFT", "234.6", "2021-02-22T15:51:52Z")), all);
    }

    @Test
    void controlQuoteAndBarFramesGiveNoTicks() throws Exception {
        List<JsonNode> frames = frames();
        for (int i : new int[] {0, 1, 2, 4, 5, 8}) {
            assertTrue(decoder.decode(frames.get(i)).isEmpty(), "frame " + i + " gave ticks");
        }
    }

    @Test
    void mixedFrameKeepsOnlyTradesInMessageOrder() throws Exception {
        assertTicks(List.of(
                tick("MSFT", "234.51", "2021-02-22T15:51:46.120456789Z"),
                tick("AAPL", "126.6", "2021-02-22T15:51:47Z")), decoder.decode(frames().get(6)));
    }

    @Test
    void frameThatIsAnObjectNotAnArrayGivesNoTicks() throws Exception {
        JsonNode objectFrame = frames().get(7);
        assertTrue(objectFrame.isObject());
        assertTrue(decoder.decode(objectFrame).isEmpty());
    }

    @Test
    void tradeCancelWithSymbolAndPriceGivesNoTick() throws Exception {
        JsonNode cancel = frames().get(10);
        assertTrue(cancel.get(0).hasNonNull("S") && cancel.get(0).hasNonNull("p"));
        assertTrue(decoder.decode(cancel).isEmpty(), "a trade cancel/error is not a trade");
    }

    @Test
    void frameWithCancelAndTradeKeepsOnlyTheTrade() throws Exception {
        assertTicks(List.of(tick("MSFT", "234.6", "2021-02-22T15:51:52Z")), decoder.decode(frames().get(11)));
    }

    @Test
    void priceKeepsTheDecimalsOfTheFrame() throws Exception {
        PriceTick t = decoder.decode(frames().get(3)).get(0);
        assertEquals(new BigDecimal("126.55"), t.price());
    }
}
