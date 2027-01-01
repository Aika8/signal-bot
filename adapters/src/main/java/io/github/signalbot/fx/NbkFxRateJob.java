package io.github.signalbot.fx;

import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.SourceFailureException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * When the official rate is read (D-016): at startup, in the morning and at 18:00, Almaty time. The cron lists every
 * attempt of a morning or an evening, 30 minutes apart; after the first good one the rest of that half-day is skipped,
 * so retries are bounded and nothing sleeps on the scheduler thread.
 *
 * <p>The operator is told once when the rate is missing or has become stale, not on every trigger. A rate can only
 * become stale at midnight, hence the check just after it.
 */
@Component
@ConditionalOnProperty(prefix = "signalbot.fx", name = "source", havingValue = "nbk")
@Order(2)
public class NbkFxRateJob implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(NbkFxRateJob.class);

    /** One morning or one evening of reading. */
    private record HalfDay(LocalDate date, boolean afternoon) {
    }

    private final NbkFxRates rates;
    private final ObjectProvider<Notifier> notifier;
    private final Clock clock;
    private HalfDay done;
    /** The last problem the operator was told about; {@code null} while the rate is usable. */
    private String told;

    public NbkFxRateJob(NbkFxRates rates, ObjectProvider<Notifier> notifier, Clock clock) {
        this.rates = rates;
        this.notifier = notifier;
        this.clock = clock;
    }

    /** After the guards are armed (order 0), before the price stream starts. A failure never stops the start-up. */
    @Override
    public void run(ApplicationArguments args) {
        read();
        tellOnce();
    }

    @Scheduled(cron = "${signalbot.fx.nbk-cron:0 0,30 9,10,18,19 * * *}", zone = "Asia/Almaty")
    public synchronized void scheduledRead() {
        LocalDateTime now = LocalDateTime.now(clock.withZone(NbkFxRates.ALMATY));
        HalfDay current = new HalfDay(now.toLocalDate(), now.getHour() >= 12);
        if (current.equals(done)) {
            return;
        }
        if (read()) {
            done = current;
        }
        tellOnce();
    }

    /** Until the first good read ever the bank is asked every 5 minutes: without a rate nothing can be valued. */
    @Scheduled(initialDelayString = "PT5M", fixedDelayString = "PT5M")
    public void readWhileMissing() {
        if (rates.missing()) {
            read();
            tellOnce();
        }
    }

    @Scheduled(cron = "0 1 0 * * *", zone = "Asia/Almaty")
    public void midnightCheck() {
        tellOnce();
    }

    private boolean read() {
        try {
            rates.refresh();
            // An ignored rate (not in force yet) is not a good read while there is none to use.
            return !rates.missing();
        } catch (RuntimeException e) {
            LOG.warn("FX rate read from NBK failed; the last good rate stays in use: {}", e.toString());
            return false;
        }
    }

    private synchronized void tellOnce() {
        String problem = problem().orElse(null);
        if (problem != null && !problem.equals(told)) {
            LOG.error("{}", problem);
            Notifier n = notifier.getIfAvailable();
            if (n != null) {
                n.alert("FX", problem);
            }
        }
        told = problem;
    }

    private Optional<String> problem() {
        try {
            return rates.staleReason().map(r -> r + ". New BUYs are rejected; exits and SELLs go on at that rate.");
        } catch (SourceFailureException e) {
            return Optional.of("No official rate has ever been read (" + e.getMessage()
                    + "). No verdict is possible until the first good read.");
        }
    }
}
