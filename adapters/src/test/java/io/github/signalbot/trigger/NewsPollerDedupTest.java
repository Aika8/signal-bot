package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.port.NewsFeed;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A news item the feed returns more than once raises one NEWS trigger (AUTO-20261214-2). */
class NewsPollerDedupTest {

    /** Fake feed like Finnhub's mapper: keeps duplicates and returns items stamped at {@code since} (inclusive). */
    private static final class InclusiveFeed implements NewsFeed {
        final List<NewsItem> published = new ArrayList<>();
        final List<Instant> calledSince = new ArrayList<>();

        @Override
        public List<NewsItem> newsSince(String symbol, Instant since) {
            calledSince.add(since);
            return published.stream()
                    .filter(i -> i.symbol().equals(symbol) && !i.ts().isBefore(since))
                    .toList();
        }
    }

    private final TriggerEvaluator evaluator =
            new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(30)));
    private final SignalDispatcher dispatcher = mock(SignalDispatcher.class);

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

    private static void clockPast(Instant t) {
        while (!Instant.now().isAfter(t.plusMillis(1))) {
            Thread.onSpinWait();
        }
    }

    @Test
    void sameItemTwiceInOnePollDispatchesOnce() {
        Instant ts = Instant.now().plusSeconds(3600);
        NewsItem item = new NewsItem("AAPL", "aapl beats", "fake", ts, "https://example.invalid/a1");
        NewsFeed feed = (symbol, since) -> List.of(item, item);

        poller(feed, "AAPL").poll();

        assertEquals(List.of("AAPL news: aapl beats"), dispatchedReasons(1));
    }

    @Test
    void itemAtTheBoundaryOfTwoPollsDispatchesOnce() {
        InclusiveFeed feed = new InclusiveFeed();
        NewsFeed publishingFeed = (symbol, since) -> {
            if (feed.calledSince.isEmpty()) {
                // published while the first poll runs: stamped at or after that poll's now,
                // which becomes the next poll's since
                feed.published.add(new NewsItem(symbol, "aapl guidance", "fake", Instant.now(),
                        "https://example.invalid/b"));
            }
            return feed.newsSince(symbol, since);
        };
        NewsPoller poller = poller(publishingFeed, "AAPL");
        clockPast(Instant.now());

        poller.poll();
        clockPast(feed.calledSince.get(0));
        poller.poll();

        Instant secondSince = feed.calledSince.get(1);
        assertEquals(false, feed.published.get(0).ts().isBefore(secondSince),
                "precondition: the inclusive feed returns the item to both polls");
        assertEquals(List.of("AAPL news: aapl guidance"), dispatchedReasons(1));
    }

    @Test
    void itemWithoutUrlIsKeyedByHeadlineAndTime() {
        Instant ts = Instant.parse("2026-12-14T08:00:00Z");
        NewsItem a = new NewsItem("AAPL", "aapl beats", "fake", ts, "");
        NewsItem sameAgain = new NewsItem("AAPL", "aapl beats", "other", ts, null);
        NewsItem otherHeadline = new NewsItem("AAPL", "aapl misses", "fake", ts, "");
        NewsFeed feed = (symbol, since) -> List.of(a, sameAgain, otherHeadline);

        NewsPoller poller = poller(feed, "AAPL");
        poller.poll();
        poller.poll();

        assertEquals(List.of("AAPL news: aapl beats", "AAPL news: aapl misses"), dispatchedReasons(2));
    }

    @Test
    void sameUrlForTwoSymbolsFiresForEach() {
        Instant ts = Instant.now().plusSeconds(3600);
        NewsFeed feed = (symbol, since) ->
                List.of(new NewsItem(symbol, "chips deal", "fake", ts, "https://example.invalid/deal"));

        poller(feed, "AAPL", "NVDA").poll();

        assertEquals(List.of("AAPL news: chips deal", "NVDA news: chips deal"), dispatchedReasons(2));
    }

    @Test
    void aNewItemInTheNextPollStillFires() {
        List<NewsItem> returned = new ArrayList<>();
        Instant ts = Instant.now().plusSeconds(3600);
        returned.add(new NewsItem("AAPL", "first", "fake", ts, "https://example.invalid/1"));
        NewsFeed feed = (symbol, since) -> List.copyOf(returned);
        NewsPoller poller = poller(feed, "AAPL");

        poller.poll();
        returned.add(new NewsItem("AAPL", "second", "fake", ts, "https://example.invalid/2"));
        poller.poll();

        assertEquals(List.of("AAPL news: first", "AAPL news: second"), dispatchedReasons(2));
    }
}
