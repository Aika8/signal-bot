package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.port.NewsFeed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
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
 */
@Component
public class NewsPoller {

    private static final Logger LOG = LoggerFactory.getLogger(NewsPoller.class);

    private final ObjectProvider<NewsFeed> newsFeed;
    private final WatchlistProperties watchlist;
    private final TriggerEvaluator evaluator;
    private final SignalDispatcher dispatcher;
    private volatile Instant since = Instant.now();
    private Set<String> previousKeys = new HashSet<>();

    public NewsPoller(ObjectProvider<NewsFeed> newsFeed, WatchlistProperties watchlist,
                      TriggerEvaluator evaluator, SignalDispatcher dispatcher) {
        this.newsFeed = newsFeed;
        this.watchlist = watchlist;
        this.evaluator = evaluator;
        this.dispatcher = dispatcher;
    }

    @Scheduled(cron = "${signalbot.trigger.news-poll-cron}")
    public void poll() {
        NewsFeed feed = newsFeed.getIfAvailable();
        if (feed == null) {
            LOG.debug("News feed disabled; skipping poll.");
            return;
        }
        Instant now = Instant.now();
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

    private static String key(String symbol, NewsItem item) {
        String url = item.url();
        if (url != null && !url.isBlank()) {
            return symbol + "|url|" + url;
        }
        return symbol + "|text|" + item.headline() + "|" + item.ts();
    }
}
