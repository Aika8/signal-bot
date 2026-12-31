package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.NewsFeed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * Polls company news for the watchlist and raises T2 (news) triggers. An item the feed returns more than once
 * (a duplicate in one response, or an item at the {@code since} boundary seen by two polls) raises one trigger:
 * items are keyed by symbol + url (headline + ts when the url is empty) and the keys of the current and the
 * previous poll are remembered.
 *
 * <p>D-015: news triggers Claude only while the US market is open. While it is closed the feed is not asked and the
 * {@code since} mark moves on, so the open does not start with a burst of overnight triggers; headlines of the last 24
 * hours still reach Claude in the context of the first trigger of the day. When the market clock fails or is absent
 * nothing is polled and the mark stays, so news of a short outage is not lost.
 */
@Component
public class NewsPoller {

    private static final Logger LOG = LoggerFactory.getLogger(NewsPoller.class);

    private final ObjectProvider<NewsFeed> newsFeed;
    private final WatchlistProperties watchlist;
    private final TriggerEvaluator evaluator;
    private final SignalDispatcher dispatcher;
    /** The US market clock; {@code null} = not wired, news is polled at any hour (as before D-015). */
    private final ObjectProvider<MarketClock> marketClock;
    private volatile Instant since = Instant.now();
    private Set<String> previousKeys = new HashSet<>();

    public NewsPoller(ObjectProvider<NewsFeed> newsFeed, WatchlistProperties watchlist,
                      TriggerEvaluator evaluator, SignalDispatcher dispatcher) {
        this(newsFeed, watchlist, evaluator, dispatcher, null);
    }

    @Autowired
    public NewsPoller(ObjectProvider<NewsFeed> newsFeed, WatchlistProperties watchlist,
                      TriggerEvaluator evaluator, SignalDispatcher dispatcher,
                      ObjectProvider<MarketClock> marketClock) {
        this.newsFeed = newsFeed;
        this.watchlist = watchlist;
        this.evaluator = evaluator;
        this.dispatcher = dispatcher;
        this.marketClock = marketClock;
    }

    @Scheduled(cron = "${signalbot.trigger.news-poll-cron}")
    public void poll() {
        NewsFeed feed = newsFeed.getIfAvailable();
        if (feed == null) {
            LOG.debug("News feed disabled; skipping poll.");
            return;
        }
        Instant now = Instant.now();
        if (marketClock != null) {
            Boolean open = usMarketOpen(now);
            if (open == null) {
                return;
            }
            if (!open) {
                LOG.debug("US market closed; news does not trigger a decision.");
                since = now;
                return;
            }
        }
        Set<String> currentKeys = new HashSet<>();
        for (String symbol : watchlist.symbols()) {
            try {
                for (NewsItem item : feed.newsSince(symbol, since)) {
                    if (item.headline() == null || item.headline().isBlank()) {
                        LOG.warn("Skipping a {} news item without a headline (url {}, at {})",
                                symbol, item.url(), item.ts());
                        continue;
                    }
                    String key = key(symbol, item);
                    if (!currentKeys.add(key) || previousKeys.contains(key)) {
                        LOG.debug("Skipping news already seen for {}: {}", symbol, item.headline());
                        continue;
                    }
                    evaluator.onNews(symbol, item.headline(), now).ifPresent(dispatcher::dispatch);
                }
            } catch (Exception e) {
                LOG.warn("News poll failed for {}: {}", symbol, e.getMessage());
            }
        }
        since = now;
        previousKeys = currentKeys;
    }

    /** Whether the US market is open, or {@code null} when that cannot be told (no clock, or it failed). */
    private Boolean usMarketOpen(Instant now) {
        MarketClock clock = marketClock.getIfAvailable();
        if (clock == null) {
            LOG.warn("No market clock (Alpaca is disabled); news is not polled.");
            return null;
        }
        try {
            return clock.isOpen(Venue.US, now);
        } catch (RuntimeException e) {
            LOG.warn("Market clock failed ({}); this news poll is skipped", e.toString());
            return null;
        }
    }

    private static String key(String symbol, NewsItem item) {
        String url = item.url();
        if (url != null && !url.isBlank()) {
            return symbol + "|url|" + url;
        }
        return symbol + "|text|" + item.headline() + "|" + item.ts();
    }
}
