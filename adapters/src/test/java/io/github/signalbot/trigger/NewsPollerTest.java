package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.port.NewsFeed;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pins how {@link NewsPoller} behaves when the feed fails for one symbol, and what happens to the
 * {@code since} mark afterwards. Behaviour is pinned as it is, not changed (SB-221).
 */
class NewsPollerTest {

    /** Fake feed: records every call, throws for the symbols in {@code failing}, filters items by {@code ts > since}. */
    private static final class FakeFeed implements NewsFeed {
        final List<NewsItem> published = new ArrayList<>();
        final Set<String> failing = new HashSet<>();
        final List<String> calledSymbols = new ArrayList<>();
        final List<Instant> calledSince = new ArrayList<>();

        @Override
        public List<NewsItem> newsSince(String symbol, Instant since) {
            calledSymbols.add(symbol);
            calledSince.add(since);
            if (failing.contains(symbol)) {
                throw new SourceFailureException("fake-news", "feed down for " + symbol);
            }
            return published.stream()
                    .filter(i -> i.symbol().equals(symbol) && i.ts().isAfter(since))
                    .toList();
        }

        Instant sinceOf(String symbol, int occurrence) {
            int seen = 0;
            for (int i = 0; i < calledSymbols.size(); i++) {
                if (calledSymbols.get(i).equals(symbol) && seen++ == occurrence) {
                    return calledSince.get(i);
                }
            }
            throw new AssertionError("no call #" + occurrence + " for " + symbol);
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

    private static NewsItem item(String symbol, String headline, Instant ts) {
        return new NewsItem(symbol, headline, "fake", ts, "https://example.invalid/" + symbol);
    }

    /** Waits until the clock has moved past {@code t}, so consecutive Instant.now() calls differ. */
    private static void clockPast(Instant t) {
        while (!Instant.now().isAfter(t.plusMillis(1))) {
            Thread.onSpinWait();
        }
    }

    @Test
    void feedThrowingForOneSymbolStillDispatchesNewsOfTheOthers() {
        FakeFeed feed = new FakeFeed();
        Instant old = Instant.parse("2000-01-01T00:00:00Z");
        feed.published.add(item("AAPL", "aapl up", Instant.now().plusSeconds(3600)));
        feed.published.add(item("NVDA", "nvda up", Instant.now().plusSeconds(3600)));
        feed.published.add(item("MSFT", "msft up", Instant.now().plusSeconds(3600)));
        feed.published.add(item("AAPL", "too old", old));
        feed.failing.add("MSFT");

        poller(feed, "AAPL", "MSFT", "NVDA").poll();

        assertEquals(List.of("AAPL", "MSFT", "NVDA"), feed.calledSymbols, "every symbol is asked, also after a failure");
        ArgumentCaptor<TriggerSignal> sent = ArgumentCaptor.forClass(TriggerSignal.class);
        verify(dispatcher, times(2)).dispatch(sent.capture());
        assertEquals(List.of("AAPL", "NVDA"), sent.getAllValues().stream().map(TriggerSignal::symbol).toList());
        assertTrue(sent.getAllValues().stream().allMatch(s -> s.type() == TriggerType.NEWS));
        assertEquals("news: aapl up", sent.getAllValues().get(0).reason());
    }

    @Test
    void feedThrowingRuntimeExceptionIsAlsoContained() {
        NewsFeed feed = (symbol, since) -> {
            if (symbol.equals("AAPL")) {
                throw new IllegalStateException("boom");
            }
            return List.of(item(symbol, symbol + " news", Instant.now()));
        };

        poller(feed, "AAPL", "MSFT").poll();

        ArgumentCaptor<TriggerSignal> sent = ArgumentCaptor.forClass(TriggerSignal.class);
        verify(dispatcher).dispatch(sent.capture());
        assertEquals("MSFT", sent.getValue().symbol());
    }

    @Test
    @SuppressWarnings("unchecked")
    void noFeedBeanMeansNothingHappens() {
        ObjectProvider<NewsFeed> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        NewsPoller poller = new NewsPoller(provider, new WatchlistProperties(List.of("AAPL", "MSFT")),
                evaluator, dispatcher);

        poller.poll();
        poller.poll();

        verify(provider, times(2)).getIfAvailable();
        verifyNoInteractions(dispatcher);
    }

    @Test
    void sinceMovesForwardForEverySymbolAfterAPollEvenWhenOneFailed() {
        FakeFeed feed = new FakeFeed();
        feed.failing.add("MSFT");
        NewsPoller poller = poller(feed, "AAPL", "MSFT");
        clockPast(Instant.now());

        poller.poll();
        Instant firstSince = feed.sinceOf("MSFT", 0);
        assertEquals(firstSince, feed.sinceOf("AAPL", 0), "one since for all symbols");
        clockPast(firstSince);

        poller.poll();
        Instant secondSinceMsft = feed.sinceOf("MSFT", 1);

        assertTrue(secondSinceMsft.isAfter(firstSince), "since moved although MSFT failed");
        assertEquals(feed.sinceOf("AAPL", 1), secondSinceMsft, "the failed symbol gets the same new since");
    }

    @Test
    void newsOfTheFailedSymbolPublishedBetweenTwoPollsIsLostOnTheNextPoll() {
        FakeFeed feed = new FakeFeed();
        feed.failing.add("MSFT");
        NewsPoller poller = poller(feed, "AAPL", "MSFT");
        Instant created = Instant.now();
        clockPast(created);

        poller.poll(); // MSFT fails; its window (since0, now1] was never read
        Instant since0 = feed.sinceOf("MSFT", 0);
        Instant publishedInGap = since0.plusNanos(1);
        feed.published.add(item("MSFT", "msft guidance cut", publishedInGap));
        clockPast(since0);

        feed.failing.clear(); // the feed recovers
        poller.poll();
        Instant since1 = feed.sinceOf("MSFT", 1);

        assertTrue(publishedInGap.isAfter(since0) && !publishedInGap.isAfter(since1),
                "precondition: the headline lies in the window the failed poll should have read");
        verify(dispatcher, never()).dispatch(any());

        poller.poll(); // and it never comes back later either
        verify(dispatcher, never()).dispatch(any());
    }
}
