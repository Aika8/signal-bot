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
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D-001 for the Alpaca stream: an error frame ({@code "T":"error"}) is logged once at ERROR with its code and
 * message, and does not drop the good trades of the same frame.
 */
class AlpacaStreamErrorFrameTest {

    private static final ObjectMapper JSON = new ObjectMapper();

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

    private List<ILoggingEvent> errors() {
        return logs.list.stream().filter(e -> e.getLevel() == Level.ERROR).toList();
    }

    @Test
    void authErrorFrameIsLoggedOnceAtError() throws Exception {
        List<PriceTick> ticks = decoder.decode(JSON.readTree("[{\"T\":\"error\",\"code\":402,\"msg\":\"auth failed\"}]"));

        assertTrue(ticks.isEmpty(), "ticks: " + ticks);
        List<ILoggingEvent> errors = errors();
        assertEquals(1, errors.size(), "errors: " + errors);
        String line = errors.get(0).getFormattedMessage();
        assertTrue(line.contains("402") && line.contains("auth failed"), line);
    }

    @Test
    void errorFrameDoesNotDropTheGoodTradeOfItsFrame() throws Exception {
        List<PriceTick> ticks = decoder.decode(JSON.readTree("["
                + "{\"T\":\"t\",\"S\":\"AAPL\",\"p\":126.55,\"t\":\"2021-02-22T15:51:44Z\"},"
                + "{\"T\":\"error\",\"code\":405,\"msg\":\"symbol limit exceeded\"}]"));

        assertEquals(1, ticks.size(), "ticks: " + ticks);
        assertEquals("AAPL", ticks.get(0).symbol());
        assertEquals(0, new BigDecimal("126.55").compareTo(ticks.get(0).price()));
        assertEquals(Instant.parse("2021-02-22T15:51:44Z"), ticks.get(0).ts());
        List<ILoggingEvent> errors = errors();
        assertEquals(1, errors.size(), "errors: " + errors);
        String line = errors.get(0).getFormattedMessage();
        assertTrue(line.contains("405") && line.contains("symbol limit exceeded"), line);
    }
}
