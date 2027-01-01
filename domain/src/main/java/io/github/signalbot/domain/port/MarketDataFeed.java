package io.github.signalbot.domain.port;

import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.PriceTick;

import java.util.Collection;
import java.util.function.Consumer;

/** Streams live prices and answers point-in-time snapshot queries. */
public interface MarketDataFeed {

    /** A handle that can also tell whether the subscription is still connected. */
    interface Subscription extends AutoCloseable {

        boolean isOpen();
    }

    /**
     * Subscribes to live ticks for the given symbols.
     *
     * @return a handle; closing it stops the subscription; a {@link Subscription} when the feed can lose its connection
     */
    AutoCloseable subscribe(Collection<String> symbols, Consumer<PriceTick> onTick);

    /** Returns the latest snapshot (last price and prior close) for a symbol. */
    PriceSnapshot snapshot(String symbol);
}
