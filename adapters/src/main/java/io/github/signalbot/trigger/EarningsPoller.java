package io.github.signalbot.trigger;

import io.github.signalbot.application.calendar.TradingDays;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.domain.model.EarningsEvent;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.port.EarningsCalendar;
import io.github.signalbot.domain.port.PortfolioReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Daily poll for upcoming earnings; raises T3 once per symbol+date when earnings
 * are within the configured number of trading days ({@link TradingDays}: weekdays,
 * holidays are ignored for now). "Today" is the {@code America/New_York} date of the injected {@link Clock}, the
 * same day the D-006 blackout counts from.
 *
 * <p>When the D-006 blackout covers the whole trigger window, a BUY of a symbol not held is certain to be rejected,
 * so T3 is not raised for it (no paid Claude call); a held symbol still gets its T3. When the portfolio cannot be
 * read, every symbol is dispatched as before.
 */
@Component
public class EarningsPoller {

    private static final Logger LOG = LoggerFactory.getLogger(EarningsPoller.class);
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    private final ObjectProvider<EarningsCalendar> earningsCalendar;
    private final WatchlistProperties watchlist;
    private final TriggerProperties props;
    private final TriggerEvaluator evaluator;
    private final SignalDispatcher dispatcher;
    private final RiskProperties risk;
    private final ObjectProvider<PortfolioReader> portfolio;
    private final Clock clock;

    /** Without the blackout (0), without a portfolio and on the system clock: every symbol in the window fires. */
    public EarningsPoller(ObjectProvider<EarningsCalendar> earningsCalendar, WatchlistProperties watchlist,
                          TriggerProperties props, TriggerEvaluator evaluator, SignalDispatcher dispatcher) {
        this(earningsCalendar, watchlist, props, evaluator, dispatcher, RiskProperties.blackoutOff(), null,
                Clock.systemUTC());
    }

    /**
     * @param risk      the D-006 blackout length; when it covers the trigger window, a symbol not held is skipped
     * @param portfolio the current holdings, read once per poll; absent or failing means "dispatch every symbol"
     * @param clock     "today", taken in {@code America/New_York}
     */
    @Autowired
    public EarningsPoller(ObjectProvider<EarningsCalendar> earningsCalendar, WatchlistProperties watchlist,
                          TriggerProperties props, TriggerEvaluator evaluator, SignalDispatcher dispatcher,
                          RiskProperties risk, ObjectProvider<PortfolioReader> portfolio, Clock clock) {
        this.earningsCalendar = earningsCalendar;
        this.watchlist = watchlist;
        this.props = props;
        this.evaluator = evaluator;
        this.dispatcher = dispatcher;
        this.risk = risk;
        this.portfolio = portfolio;
        this.clock = clock;
    }

    @Scheduled(cron = "${signalbot.trigger.earnings-poll-cron}")
    public void poll() {
        EarningsCalendar calendar = earningsCalendar.getIfAvailable();
        if (calendar == null) {
            LOG.debug("Earnings calendar disabled; skipping poll.");
            return;
        }
        LocalDate today = LocalDate.now(clock.withZone(NEW_YORK));
        LocalDate horizon = today.plusDays(14);
        Instant now = clock.instant();
        int blackout = risk.earningsBlackoutTradingDays();
        // 0 = blackout off (EarningsBlackout.blocks), so nothing is certain to be rejected and nothing is skipped.
        boolean blackoutCoversWindow = blackout > 0 && blackout >= props.earningsWithinTradingDays();
        Set<String> held = blackoutCoversWindow ? heldSymbols() : null;
        for (String symbol : watchlist.symbols()) {
            try {
                for (EarningsEvent event : calendar.upcoming(symbol, today, horizon)) {
                    if (withinTradingDays(today, event.date(), props.earningsWithinTradingDays())) {
                        if (held != null && !held.contains(symbol)) {
                            LOG.info("Earnings T3 skipped for {} on {}: not held, and a BUY is inside the earnings "
                                    + "blackout (D-006)", symbol, event.date());
                            continue;
                        }
                        evaluator.onEarnings(symbol, event.date(), now).ifPresent(dispatcher::dispatch);
                    }
                }
            } catch (Exception e) {
                LOG.warn("Earnings poll failed for {}: {}", symbol, e.getMessage());
            }
        }
    }

    /** The held symbols, or {@code null} when the portfolio is absent or cannot be read (then nothing is skipped). */
    private Set<String> heldSymbols() {
        PortfolioReader reader = portfolio == null ? null : portfolio.getIfAvailable();
        if (reader == null) {
            LOG.info("No portfolio reader; earnings triggers are dispatched for every symbol.");
            return null;
        }
        try {
            return reader.read().positions().stream().map(Position::secCode).collect(Collectors.toSet());
        } catch (RuntimeException e) {
            LOG.warn("Portfolio read failed ({}); earnings triggers are dispatched for every symbol.", e.getMessage());
            return null;
        }
    }

    /** Kept for existing callers and tests; the rule lives in {@link TradingDays}. */
    static boolean withinTradingDays(LocalDate from, LocalDate target, int maxTradingDays) {
        return TradingDays.withinTradingDays(from, target, maxTradingDays);
    }
}
