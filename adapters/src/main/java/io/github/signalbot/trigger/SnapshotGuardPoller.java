package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.config.SchedulingConfig;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.Notifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * REST safety net for the exit guard: polls a snapshot for each armed symbol and
 * runs the guard. Covers websocket gaps (when ticks stop, the snapshot still
 * catches a breached stop/take-profit).
 *
 * <p>When a symbol's snapshot fails or has no price, the operator is told once per outage
 * (AUTO-20261217-20): the stop is then unwatched and has to be watched by hand. A poll with a
 * price, or disarming the symbol, ends the outage.
 */
@Component
public class SnapshotGuardPoller {

    private static final Logger LOG = LoggerFactory.getLogger(SnapshotGuardPoller.class);

    private final ExitGuard exitGuard;
    private final ContextAssembler assembler;
    private final ExitGuardHandler exitHandler;
    private final TrailingStateWriter trailingWriter;
    private final ObjectProvider<Notifier> notifier;
    private final Set<String> alerted = ConcurrentHashMap.newKeySet();

    public SnapshotGuardPoller(ExitGuard exitGuard, ContextAssembler assembler, ExitGuardHandler exitHandler,
                               TrailingStateWriter trailingWriter) {
        this(exitGuard, assembler, exitHandler, trailingWriter, null);
    }

    @Autowired
    public SnapshotGuardPoller(ExitGuard exitGuard, ContextAssembler assembler, ExitGuardHandler exitHandler,
                               TrailingStateWriter trailingWriter, ObjectProvider<Notifier> notifier) {
        this.exitGuard = exitGuard;
        this.assembler = assembler;
        this.exitHandler = exitHandler;
        this.trailingWriter = trailingWriter;
        this.notifier = notifier;
    }

    @Scheduled(fixedDelayString = "${signalbot.trigger.guard-snapshot-ms:30000}", scheduler = SchedulingConfig.EXITS)
    public void poll() {
        Set<String> armed = exitGuard.armedSymbols();
        alerted.retainAll(armed);
        for (String symbol : armed) {
            PriceSnapshot snapshot;
            try {
                snapshot = assembler.snapshot(symbol);
            } catch (Exception e) {
                LOG.warn("Snapshot guard check failed for {}: {}", symbol, e.getMessage());
                alertUnchecked(symbol);
                continue;
            }
            if (snapshot == null || snapshot.last() == null) {
                alertUnchecked(symbol);
                continue;
            }
            alerted.remove(symbol);
            try {
                exitGuard.onPrice(symbol, snapshot.last()).ifPresent(exitHandler::handle);
                trailingWriter.afterPrice(symbol);
            } catch (Exception e) {
                LOG.warn("Snapshot guard check failed for {}: {}", symbol, e.getMessage());
            }
        }
    }

    private void alertUnchecked(String symbol) {
        if (notifier == null || !alerted.add(symbol)) {
            return;
        }
        try {
            Notifier n = notifier.getIfAvailable();
            if (n != null) {
                n.alert(symbol, "the stop of " + symbol
                        + " is not being checked: no price from the market feed; watch it by hand");
            }
        } catch (Exception e) {
            LOG.warn("Could not alert that the stop of {} is not being checked: {}", symbol, e.getMessage());
        }
    }
}
