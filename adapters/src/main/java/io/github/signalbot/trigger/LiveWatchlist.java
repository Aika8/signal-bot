package io.github.signalbot.trigger;

import io.github.signalbot.config.Watchlist;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.WatchlistStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What the bot watches now (D-018): {@code signalbot.watchlist.symbols} when it is set, else the approved list of the
 * market scan; held symbols are always added, so a stock is never dropped while it is held.
 *
 * <p>When the database cannot be read the last known list is used; before the first good read the failure is thrown.
 */
@Component
@Primary
public class LiveWatchlist implements Watchlist {

    private static final Logger LOG = LoggerFactory.getLogger(LiveWatchlist.class);

    private final WatchlistProperties configured;
    private final WatchlistStore approved;
    private final PositionStore positions;
    private volatile List<String> lastKnown;

    public LiveWatchlist(WatchlistProperties configured, WatchlistStore approved, PositionStore positions) {
        this.configured = configured;
        this.approved = approved;
        this.positions = positions;
    }

    @Override
    public List<String> symbols() {
        try {
            Set<String> symbols = new LinkedHashSet<>();
            if (configured.symbols().isEmpty()) {
                approved.active().forEach(w -> symbols.add(w.symbol()));
            } else {
                symbols.addAll(configured.symbols());
            }
            positions.findAll().stream().filter(p -> p.quantity().signum() > 0).forEach(p -> symbols.add(p.secCode()));
            lastKnown = List.copyOf(symbols);
            return lastKnown;
        } catch (RuntimeException e) {
            if (lastKnown == null) {
                throw e;
            }
            LOG.warn("Cannot read the watchlist ({}); using the last known one: {}", e.toString(), lastKnown);
            return lastKnown;
        }
    }
}
