package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.config.Watchlist;
import io.github.signalbot.domain.model.PriceTick;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.MarketDataFeed;
import io.github.signalbot.domain.port.Notifier;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Subscribes to the live price stream (if enabled). Each tick raises T1 (price
 * move) triggers and is checked against the protective exit guard.
 *
 * <p>D-018: once a minute the stream is checked, off the scheduler thread, and opened again when the watchlist changed,
 * the connection was lost, or no tick came for {@link #SILENCE} while the US market is open (a laptop that slept keeps
 * a dead socket "open"). Stops do not depend on it: {@code SnapshotGuardPoller} checks them by request. After
 * {@link #FAILURES_BEFORE_ALERT} failures in a row the operator is told once, until it works again. A stream that opens
 * and is lost or stays silent is a failure too: a refused key or a second connection shows only that way.
 */
@Component
public class PriceStreamRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(PriceStreamRunner.class);
    /** No tick for this long in market hours means the connection is dead. */
    static final Duration SILENCE = Duration.ofMinutes(5);
    static final int FAILURES_BEFORE_ALERT = 5;
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final LocalTime OPEN = LocalTime.of(9, 30);
    private static final LocalTime CLOSE = LocalTime.of(16, 0);
    private static final String LOST = "the connection was lost";
    private static final String SILENT = "no price for " + SILENCE.toMinutes() + " min";

    private final ObjectProvider<MarketDataFeed> marketDataFeed;
    private final Watchlist watchlist;
    private final TriggerEvaluator evaluator;
    private final SignalDispatcher dispatcher;
    private final ExitGuard exitGuard;
    private final ExitGuardHandler exitHandler;
    private final TrailingStateWriter trailingWriter;
    private final ObjectProvider<MarketClock> marketClock;
    private final ObjectProvider<Notifier> notifier;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("price-stream-check").factory());
    private final AtomicBoolean checking = new AtomicBoolean();
    private AutoCloseable subscription;
    private Set<String> subscribed = Set.of();
    private int failures;
    /** Whether the operator knows that the stream is down. */
    private boolean told;
    /** The last failure was silence, which only a price disproves. */
    private boolean silent;
    private volatile Instant lastTick = Instant.EPOCH;
    /** Whether the open stream has brought a price yet. */
    private volatile boolean ticked;

    public PriceStreamRunner(ObjectProvider<MarketDataFeed> marketDataFeed, Watchlist watchlist,
                             TriggerEvaluator evaluator, SignalDispatcher dispatcher,
                             ExitGuard exitGuard, ExitGuardHandler exitHandler,
                             TrailingStateWriter trailingWriter) {
        this(marketDataFeed, watchlist, evaluator, dispatcher, exitGuard, exitHandler, trailingWriter, null, null,
                Clock.systemUTC());
    }

    @Autowired
    public PriceStreamRunner(ObjectProvider<MarketDataFeed> marketDataFeed, Watchlist watchlist,
                             TriggerEvaluator evaluator, SignalDispatcher dispatcher,
                             ExitGuard exitGuard, ExitGuardHandler exitHandler,
                             TrailingStateWriter trailingWriter, ObjectProvider<MarketClock> marketClock,
                             ObjectProvider<Notifier> notifier, Clock clock) {
        this.marketDataFeed = marketDataFeed;
        this.watchlist = watchlist;
        this.evaluator = evaluator;
        this.dispatcher = dispatcher;
        this.exitGuard = exitGuard;
        this.exitHandler = exitHandler;
        this.trailingWriter = trailingWriter;
        this.marketClock = marketClock;
        this.notifier = notifier;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (marketDataFeed.getIfAvailable() == null) {
            LOG.info("Market data feed disabled; price-move triggers and tick-based exits inactive.");
            return;
        }
        check();
        if (subscription == null && failures == 0) {
            LOG.warn("The watchlist is empty: nothing is watched. Send /scan and approve a list, or set WATCHLIST.");
        }
    }

    /** Opening a connection can take long; the scheduler thread also checks the stops, so it never waits here. */
    @Scheduled(initialDelayString = "${signalbot.trigger.stream-check-ms:60000}",
            fixedDelayString = "${signalbot.trigger.stream-check-ms:60000}")
    public void scheduledCheck() {
        if (checking.compareAndSet(false, true)) {
            executor.execute(() -> {
                try {
                    check();
                } finally {
                    checking.set(false);
                }
            });
        }
    }

    /** Opens the stream when it is not open, lost, silent in market hours, or open for another list of symbols. */
    synchronized void check() {
        MarketDataFeed feed = marketDataFeed.getIfAvailable();
        if (feed == null) {
            return;
        }
        try {
            Set<String> wanted = Set.copyOf(watchlist.symbols());
            if (wanted.isEmpty()) {
                if (subscription != null) {
                    close();
                }
                LOG.debug("The watchlist is empty; no price stream.");
                return;
            }
            String reason = reopenReason(wanted);
            if (reason == null) {
                if (ticked || !silent && !marketOpen(clock.instant())) {
                    recovered();
                }
                return;
            }
            if (reason.equals(LOST) || reason.equals(SILENT)) {
                silent = reason.equals(SILENT);
                failed(null);
            }
            LOG.info("Opening the price stream ({}): {}", reason, wanted);
            close();
            lastTick = clock.instant();
            ticked = false;
            subscription = feed.subscribe(wanted, this::onTick);
            subscribed = wanted;
        } catch (RuntimeException e) {
            silent = false;
            failed(e);
        }
    }

    private void failed(RuntimeException e) {
        failures++;
        LOG.error("The price stream does not work ({} times in a row); trying again", failures, e);
        if (failures >= FAILURES_BEFORE_ALERT && !told) {
            told = tell("is down: price-move signals are off, stops are still checked by request. Still trying");
        }
    }

    /** The stream brought a price, or stayed open for a minute while the market is closed. */
    private void recovered() {
        failures = 0;
        silent = false;
        if (told && tell("works again")) {
            told = false;
        }
    }

    private String reopenReason(Set<String> wanted) {
        if (subscription == null) {
            return "not open";
        }
        if (!wanted.equals(subscribed)) {
            return "the watchlist changed";
        }
        if (subscription instanceof MarketDataFeed.Subscription s && !s.isOpen()) {
            return LOST;
        }
        Instant now = clock.instant();
        if (now.isBefore(lastTick.plus(SILENCE)) || !marketOpen(now)) {
            return null;
        }
        return SILENT;
    }

    /** {@code false} without a clock. When the clock fails, the regular session hours decide (holidays unknown). */
    private boolean marketOpen(Instant now) {
        MarketClock market = marketClock == null ? null : marketClock.getIfAvailable();
        if (market == null) {
            return false;
        }
        try {
            return market.isOpen(Venue.US, now);
        } catch (RuntimeException e) {
            LOG.warn("Market clock failed ({}); checking the price stream by the regular hours", e.toString());
            ZonedDateTime newYork = now.atZone(NEW_YORK);
            LocalTime time = newYork.toLocalTime();
            return newYork.getDayOfWeek().getValue() <= 5 && !time.isBefore(OPEN) && time.isBefore(CLOSE);
        }
    }

    private void onTick(PriceTick tick) {
        lastTick = clock.instant();
        ticked = true;
        try {
            exitGuard.onPrice(tick.symbol(), tick.price()).ifPresent(exitHandler::handle);
        } catch (Exception e) {
            // Like SnapshotGuardPoller: a failed exit step must not skip the trailing write and the evaluator
            // for this tick, nor escape into the feed and drop the remaining ticks of the same message.
            LOG.warn("Exit check failed for {}: {}", tick.symbol(), e.getMessage());
        }
        trailingWriter.afterPrice(tick.symbol());
        evaluator.onPriceTick(tick.symbol(), tick.price(), tick.ts()).ifPresent(dispatcher::dispatch);
    }

    /** @return whether the message went out; one that did not is sent again at the next check */
    private boolean tell(String message) {
        Notifier n = notifier == null ? null : notifier.getIfAvailable();
        if (n == null) {
            return false;
        }
        try {
            return n.deliver("Price stream", message);
        } catch (RuntimeException e) {
            LOG.warn("Could not send the price stream alert: {}", e.toString());
            return false;
        }
    }

    private void close() {
        AutoCloseable old = subscription;
        subscription = null;
        subscribed = Set.of();
        if (old != null) {
            try {
                old.close();
            } catch (Exception e) {
                LOG.warn("Failed to close market-data subscription: {}", e.getMessage());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
        synchronized (this) {
            close();
        }
    }
}
