package io.github.signalbot.trigger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.EarningsEvent;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.EarningsCalendar;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** AUTO-20261203-5: T3 uses the New York date and skips a symbol not held when the D-006 blackout covers it. */
class EarningsPollerBlackoutTest {

    // Wednesday 2026-12-02, 10:00 in New York.
    private static final Clock WED = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate THU = LocalDate.of(2026, 12, 3);

    private final List<TriggerSignal> dispatched = new ArrayList<>();
    private final List<LocalDate> askedFrom = new ArrayList<>();
    private final SignalDispatcher dispatcher = new SignalDispatcher(null, null, null) {
        @Override
        public void dispatch(TriggerSignal signal) {
            dispatched.add(signal);
        }
    };
    private LocalDate eventDate = THU;
    private final EarningsCalendar calendar = (symbol, from, to) -> {
        askedFrom.add(from);
        return List.of(new EarningsEvent(symbol, eventDate));
    };
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void attachLog() {
        logger = (Logger) LoggerFactory.getLogger(EarningsPoller.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detachLog() {
        logger.detachAppender(logs);
    }

    @Test
    void notHeldSymbolIsSkippedWhenTheBlackoutCoversTheTriggerWindow() {
        poller(2, 2, provider(() -> portfolio("AAPL")), WED).poll();

        assertEquals(List.of("AAPL"), symbols());
        assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == Level.INFO
                && e.getFormattedMessage().contains("MSFT")), "the skip is logged at INFO");
    }

    @Test
    void blackoutOffDispatchesBoth() {
        poller(2, 0, provider(() -> portfolio("AAPL")), WED).poll();

        assertEquals(List.of("AAPL", "MSFT"), symbols());
    }

    @Test
    void blackoutOffAndTriggerWindowZeroDispatchesBothForEarningsToday() {
        eventDate = LocalDate.of(2026, 12, 2);

        poller(0, 0, provider(() -> portfolio("AAPL")), WED).poll();

        assertEquals(List.of("AAPL", "MSFT"), symbols());
    }

    @Test
    void blackoutShorterThanTheTriggerWindowDispatchesBoth() {
        poller(2, 1, provider(() -> portfolio("AAPL")), WED).poll();

        assertEquals(List.of("AAPL", "MSFT"), symbols());
    }

    @Test
    void failingPortfolioDispatchesBoth() {
        poller(2, 2, provider(() -> {
            throw new SourceFailureException("paper", "down");
        }), WED).poll();

        assertEquals(List.of("AAPL", "MSFT"), symbols());
    }

    @Test
    void absentPortfolioDispatchesBoth() {
        poller(2, 2, provider(null), WED).poll();

        assertEquals(List.of("AAPL", "MSFT"), symbols());
    }

    @Test
    void todayIsTheNewYorkDate() {
        Clock lateEvening = Clock.fixed(Instant.parse("2026-12-03T02:00:00Z"), ZoneOffset.UTC);

        poller(2, 2, provider(() -> portfolio("AAPL")), lateEvening).poll();

        assertEquals(List.of(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 2)), askedFrom);
        assertEquals(List.of("AAPL"), symbols());
    }

    private List<String> symbols() {
        return dispatched.stream().map(TriggerSignal::symbol).toList();
    }

    private EarningsPoller poller(int withinTradingDays, int blackout, ObjectProvider<PortfolioReader> portfolio,
                                  Clock clock) {
        @SuppressWarnings("unchecked")
        ObjectProvider<EarningsCalendar> calendars = mock(ObjectProvider.class);
        when(calendars.getIfAvailable()).thenReturn(calendar);
        TriggerProperties props = new TriggerProperties(false, null, 0, 0, withinTradingDays, null, null);
        TriggerEvaluator evaluator = new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"),
                Duration.ofMinutes(15)));
        return new EarningsPoller(calendars, new WatchlistProperties(List.of("AAPL", "MSFT")), props, evaluator,
                dispatcher, new RiskProperties(blackout), portfolio, clock);
    }

    private static ObjectProvider<PortfolioReader> provider(PortfolioReader reader) {
        @SuppressWarnings("unchecked")
        ObjectProvider<PortfolioReader> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(reader);
        return p;
    }

    private static Portfolio portfolio(String symbol) {
        BigDecimal q = BigDecimal.TEN;
        Position held = new Position(symbol, null, Venue.US, q, q, new BigDecimal("100"), new BigDecimal("100"),
                Ccy.USD, new BigDecimal("500000"), BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.parse("2026-11-01T15:00:00Z"));
        return new Portfolio(List.of(held), new BigDecimal("1000000"), Map.of(), Instant.EPOCH);
    }
}
