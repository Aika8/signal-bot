package io.github.signalbot.market;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.PriceTick;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D-001 for {@link AlpacaStreamDecoder}: a trade message it cannot read is dropped and logged at WARN once,
 * never turned into a tick (no current-time fallback), and the good messages of the same frame still become ticks.
 */
class AlpacaStreamStrictTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String GOOD_BEFORE = "{\"T\":\"t\",\"S\":\"AAPL\",\"p\":126.55,\"t\":\"2021-02-22T15:51:44Z\"}";
    private static final String GOOD_AFTER = "{\"T\":\"t\",\"S\":\"MSFT\",\"p\":\"234.5\",\"t\":\"2021-02-22T15:51:46Z\"}";

    private final AlpacaStreamDecoder decoder = new AlpacaStreamDecoder();
    private Logger logger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(AlpacaStreamDecoder.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private List<PriceTick> decode(String... messages) throws Exception {
        return decoder.decode(JSON.readTree("[" + String.join(",", messages) + "]"));
    }

    private long warnings() {
        return logs.list.stream().filter(e -> e.getLevel() == Level.WARN).count();
    }

    private void assertOnlyTheGoodTicks(List<PriceTick> ticks) {
        assertEquals(2, ticks.size(), "ticks: " + ticks);
        assertEquals("AAPL", ticks.get(0).symbol());
        assertEquals(0, new BigDecimal("126.55").compareTo(ticks.get(0).price()));
        assertEquals(Instant.parse("2021-02-22T15:51:44Z"), ticks.get(0).ts());
        assertEquals("MSFT", ticks.get(1).symbol());
        assertEquals(0, new BigDecimal("234.5").compareTo(ticks.get(1).price()));
        assertEquals(Instant.parse("2021-02-22T15:51:46Z"), ticks.get(1).ts());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":100.5}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":100.5,\"t\":\"\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":100.5,\"t\":null}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":100.5,\"t\":\"yesterday\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":100.5,\"t\":\"2021-02-22 15:51:45\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":100.5,\"t\":1613994705}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":\"abc\",\"t\":\"2021-02-22T15:51:45Z\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":true,\"t\":\"2021-02-22T15:51:45Z\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":{},\"t\":\"2021-02-22T15:51:45Z\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":null,\"t\":\"2021-02-22T15:51:45Z\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"t\":\"2021-02-22T15:51:45Z\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":0,\"t\":\"2021-02-22T15:51:45Z\"}",
            "{\"T\":\"t\",\"S\":\"BAD\",\"p\":\"-1.5\",\"t\":\"2021-02-22T15:51:45Z\"}",
            "{\"T\":\"t\",\"p\":100.5,\"t\":\"2021-02-22T15:51:45Z\"}"
    })
    void brokenTradeIsDroppedWithOneWarningAndItsNeighboursStay(String broken) throws Exception {
        List<PriceTick> ticks = decode(GOOD_BEFORE, broken, GOOD_AFTER);

        assertOnlyTheGoodTicks(ticks);
        assertTrue(ticks.stream().noneMatch(t -> "BAD".equals(t.symbol())), "broken trade became a tick");
        assertEquals(1, warnings(), "one WARN per broken message: " + logs.list);
    }

    @Test
    void eachBrokenTradeOfAFrameIsWarnedOnce() throws Exception {
        List<PriceTick> ticks = decode(
                "{\"T\":\"t\",\"S\":\"BAD\",\"p\":100.5}",
                GOOD_BEFORE,
                "{\"T\":\"t\",\"S\":\"BAD\",\"p\":\"x\",\"t\":\"2021-02-22T15:51:45Z\"}",
                GOOD_AFTER,
                "{\"T\":\"t\",\"S\":\"BAD\",\"p\":1,\"t\":\"not-a-time\"}");

        assertOnlyTheGoodTicks(ticks);
        assertEquals(3, warnings(), "logs: " + logs.list);
    }

    @Test
    void wellFormedFrameLogsNoWarning() throws Exception {
        assertOnlyTheGoodTicks(decode("{\"T\":\"success\",\"msg\":\"authenticated\"}", GOOD_BEFORE,
                "{\"T\":\"q\",\"S\":\"AAPL\",\"bp\":1}", GOOD_AFTER));
        assertEquals(0, warnings(), "logs: " + logs.list);
    }

    @Test
    void nonTradeMessagesWithoutTimestampAreNotWarned() throws Exception {
        assertTrue(decode("{\"T\":\"subscription\",\"trades\":[\"AAPL\"]}", "{\"T\":\"x\",\"S\":\"AAPL\"}").isEmpty());
        assertEquals(0, warnings(), "logs: " + logs.list);
    }
}
