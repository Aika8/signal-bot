package io.github.signalbot.trigger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.port.NewsFeed;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A news item without a headline raises no NEWS trigger and does not stop the rest of the poll (AUTO-20261217-21). */
class NewsPollerBlankHeadlineTest {

    private final TriggerEvaluator evaluator =
            new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(30)));
    private final SignalDispatcher dispatcher = mock(SignalDispatcher.class);
    private final Logger pollerLogger = (Logger) LoggerFactory.getLogger(NewsPoller.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void attachLogs() {
        logs.start();
        pollerLogger.addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        pollerLogger.detachAppender(logs);
    }

    @SuppressWarnings("unchecked")
    private NewsPoller poller(NewsFeed feed, String... symbols) {
        ObjectProvider<NewsFeed> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(feed);
        return new NewsPoller(provider, new WatchlistProperties(List.of(symbols)), evaluator, dispatcher);
    }

    private List<String> dispatchedReasons(int expected) {
        ArgumentCaptor<TriggerSignal> sent = ArgumentCaptor.forClass(TriggerSignal.class);
        verify(dispatcher, times(expected)).dispatch(sent.capture());
        return sent.getAllValues().stream().map(s -> s.symbol() + " " + s.reason()).toList();
    }

    private List<String> warnings() {
        return logs.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void onlyTheItemWithAHeadlineRaisesATrigger() {
        Instant ts = Instant.parse("2026-12-17T14:00:00Z");
        NewsFeed feed = (symbol, since) -> List.of(
                new NewsItem("AAPL", "", "fake", ts, "https://example.invalid/empty"),
                new NewsItem("AAPL", "   ", "fake", ts.plusSeconds(1), "https://example.invalid/spaces"),
                new NewsItem("AAPL", null, "fake", ts.plusSeconds(2), "https://example.invalid/null"),
                new NewsItem("AAPL", "aapl beats", "fake", ts.plusSeconds(3), "https://example.invalid/beats"));

        poller(feed, "AAPL").poll();

        assertEquals(List.of("AAPL news: aapl beats"), dispatchedReasons(1));
        List<String> warnings = warnings();
        assertEquals(3, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("AAPL") && warnings.get(0).contains("https://example.invalid/empty")
                && warnings.get(0).contains(ts.toString()), warnings.get(0));
        assertTrue(warnings.get(1).contains("AAPL") && warnings.get(1).contains("https://example.invalid/spaces")
                && warnings.get(1).contains(ts.plusSeconds(1).toString()), warnings.get(1));
        assertTrue(warnings.get(2).contains("AAPL") && warnings.get(2).contains("https://example.invalid/null")
                && warnings.get(2).contains(ts.plusSeconds(2).toString()), warnings.get(2));
    }

    @Test
    void anItemWithoutAHeadlineDoesNotStopOtherSymbols() {
        Instant ts = Instant.parse("2026-12-17T14:00:00Z");
        NewsFeed feed = (symbol, since) -> symbol.equals("AAPL")
                ? List.of(new NewsItem("AAPL", "", "fake", ts, "https://example.invalid/a"),
                        new NewsItem("AAPL", "aapl beats", "fake", ts, "https://example.invalid/b"))
                : List.of(new NewsItem(symbol, "nvda deal", "fake", ts, "https://example.invalid/c"));

        poller(feed, "AAPL", "NVDA").poll();

        assertEquals(List.of("AAPL news: aapl beats", "NVDA news: nvda deal"), dispatchedReasons(2));
        assertEquals(1, warnings().size(), warnings().toString());
    }
}
