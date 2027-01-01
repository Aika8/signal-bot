package io.github.signalbot.fx;

import io.github.signalbot.config.FxSourceProperties;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.PositionStore;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * The last good official rate (D-016): the newest saved one from the moment the service starts, then whatever
 * {@link #refresh()} accepts. A failed read never removes or replaces it.
 *
 * <p>Two dates are refused: one after today in Almaty (the bank may publish tomorrow's rate in the afternoon; the
 * morning read takes it once it is in force) and one older than the rate already held.
 */
@Component
@ConditionalOnProperty(prefix = "signalbot.fx", name = "source", havingValue = "nbk")
public class NbkFxRates implements FxRateSource {

    private static final Logger LOG = LoggerFactory.getLogger(NbkFxRates.class);
    static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    private final NbkRatesClient client;
    private final FxRateStore store;
    private final int maxAgeDays;
    private final Clock clock;
    /** {@code null} = not wired: the start-up does not look at the held positions. */
    private final PositionStore positions;
    private volatile FxSnapshot last;

    public NbkFxRates(NbkRatesClient client, FxRateStore store, FxSourceProperties props, Clock clock) {
        this(client, store, props, clock, null);
    }

    @Autowired
    public NbkFxRates(NbkRatesClient client, FxRateStore store, FxSourceProperties props, Clock clock,
                      PositionStore positions) {
        this.positions = positions;
        this.client = client;
        this.store = store;
        this.maxAgeDays = props.maxAgeDays();
        this.clock = clock;
    }

    /** Before anything converts: scheduled jobs start earlier than the application runners. */
    @PostConstruct
    void loadSaved() {
        try {
            last = store.newest(FxSnapshot.NBK, today()).orElse(null);
        } catch (RuntimeException e) {
            LOG.error("Cannot load the saved FX rate; waiting for the first read from NBK", e);
            return;
        }
        if (last == null) {
            LOG.info("No saved FX rate yet; waiting for the first read from NBK");
            requireRateForHeldPositions();
        } else {
            LOG.info("Loaded the saved FX rate: {}", describe(last));
        }
    }

    /**
     * Without any rate an exit could not be booked and its guard would be gone. That can only happen on the very first
     * start with this source over positions bought before, so the bank is read here, before any stop is checked, and
     * without an answer the service does not start. Later a rate is always held: no BUY is possible without one.
     */
    private void requireRateForHeldPositions() {
        if (positions == null || positions.findAll().stream().noneMatch(p -> p.quantity().signum() > 0)) {
            return;
        }
        RuntimeException cause = null;
        try {
            refresh();
        } catch (RuntimeException e) {
            cause = e;
        }
        if (missing()) {
            throw new IllegalStateException("There are held positions, but no rate from NBK in force today yet, so"
                    + " their stops could not sell. Start again later, or with FX_SOURCE=fixed until then.", cause);
        }
    }

    /** Whether no rate was ever accepted. */
    public boolean missing() {
        return last == null;
    }

    /**
     * Reads the bank once and keeps the result when it is usable.
     *
     * @throws RuntimeException when the read failed; the last good rate stays in use
     */
    public synchronized void refresh() {
        FxSnapshot read = client.fetch();
        if (read.date().isAfter(today())) {
            LOG.info("FX rate for {} is not in force yet; ignored", read.date());
            return;
        }
        FxSnapshot held = last;
        if (held != null && read.date().isBefore(held.date())) {
            LOG.warn("NBK answered with the rate of {}, older than the one in use ({}); ignored", read.date(),
                    held.date());
            return;
        }
        last = read;
        LOG.info("Accepted FX rate: {}", describe(read));
        try {
            store.save(read, clock.instant());
        } catch (RuntimeException e) {
            LOG.error("FX rate for {} is in use but could not be saved; a restart would not find it", read.date(), e);
        }
    }

    @Override
    public FxSnapshot current() {
        FxSnapshot held = last;
        if (held == null) {
            throw new SourceFailureException("fx", "no FX rate read yet");
        }
        return held;
    }

    @Override
    public Optional<String> staleReason() {
        LocalDate date = current().date();
        if (ChronoUnit.DAYS.between(date, today()) <= maxAgeDays) {
            return Optional.empty();
        }
        return Optional.of("FX rate is stale: the last NBK rate is for " + date + ", more than " + maxAgeDays
                + " days ago");
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ALMATY));
    }

    private static String describe(FxSnapshot rates) {
        return "USD/KZT " + rates.usdKzt().toPlainString() + ", EUR/KZT " + rates.eurKzt().toPlainString() + " for "
                + rates.date() + " from " + rates.source();
    }
}
