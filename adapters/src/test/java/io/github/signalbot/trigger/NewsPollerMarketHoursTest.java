package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.NewsFeed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** D-015: news raises a trigger (a paid Claude call) only while the US market is open. */
class NewsPollerMarketHoursTest {

    private final NewsFeed feed = mock(NewsFeed.class);
    private final MarketClock market = mock(MarketClock.class);
    private final SignalDispatcher dispatcher = mock(SignalDispatcher.class);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private NewsPoller poller(MarketClock clock) {
        return new NewsPoller(provider(feed), new WatchlistProperties(List.of("AAPL")),
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))), dispatcher,
                provider(clock));
    }

    private void marketOpen(boolean open) {
        when(market.isOpen(eq(Venue.US), any())).thenReturn(open);
    }

    private Instant askedSince() {
        ArgumentCaptor<Instant> since = ArgumentCaptor.forClass(Instant.class);
        verify(feed).newsSince(eq("AAPL"), since.capture());
        return since.getValue();
    }

    @BeforeEach
    void news() {
        when(feed.newsSince(eq("AAPL"), any())).thenReturn(List.of(
                new NewsItem("AAPL", "aapl up", "fake", Instant.now(), "https://example.invalid/a")));
    }

    @Test
    void closedMarketAsksNothingAndTriggersNothing() {
        marketOpen(false);

        poller(market).poll();

        verifyNoInteractions(feed, dispatcher);
    }

    @Test
    void openMarketTriggers() {
        marketOpen(true);

        poller(market).poll();

        verify(dispatcher).dispatch(any());
    }

    @Test
    void theOpenDoesNotReplayOvernightNews() {
        NewsPoller poller = poller(market);
        marketOpen(false);
        Instant beforeClosedPoll = Instant.now();
        poller.poll();
        marketOpen(true);

        poller.poll();

        assertFalse(askedSince().isBefore(beforeClosedPoll));
    }

    @Test
    void aFailingClockSkipsThePollAndKeepsTheMark() {
        Instant beforeStart = Instant.now();
        NewsPoller poller = poller(market);
        Instant afterStart = Instant.now();
        when(market.isOpen(eq(Venue.US), any())).thenThrow(new IllegalStateException("alpaca down"));
        poller.poll();
        verifyNoInteractions(feed, dispatcher);
        org.mockito.Mockito.reset(market);
        marketOpen(true);

        poller.poll();

        Instant since = askedSince();
        assertTrue(!since.isBefore(beforeStart) && !since.isAfter(afterStart), "the mark moved to " + since);
    }

    @Test
    void withoutAClockNothingIsPolled() {
        poller(null).poll();

        verifyNoInteractions(feed, dispatcher);
        assertEquals(0, org.mockito.Mockito.mockingDetails(market).getInvocations().size());
    }
}
