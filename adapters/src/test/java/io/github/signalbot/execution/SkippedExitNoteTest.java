package io.github.signalbot.execution;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Skipping a protective exit while the shares are still held tells the operator the position now runs without a stop
 * (AUTO-20261214-1); a MANUAL exit that expires unfilled logs the same sentence at WARN.
 */
class SkippedExitNoteTest {

    private static final long ID = 31L;
    private static final String SYMBOL = "AAPL";

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PaperWallet paperWallet = mock(PaperWallet.class);
    private final PositionGuardStore guardStore = mock(PositionGuardStore.class);
    private final PositionStore positionStore = mock(PositionStore.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(ExecutionService.class);

    @BeforeEach
    void attachLogs() {
        logs.start();
        serviceLogger.addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        serviceLogger.detachAppender(logs);
    }

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> gateway = mock(ObjectProvider.class);
        when(gateway.getIfAvailable()).thenReturn(null);
        ObjectProvider<PositionStore> positions = mock(ObjectProvider.class);
        when(positions.getIfAvailable()).thenReturn(positionStore);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ofSeconds(60), 15000);
        TriggerEvaluator evaluator = new TriggerEvaluator(
                new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));
        return new ExecutionService(store, paperWallet, gateway, props, new ExitGuard(), guardStore, evaluator,
                assembler, TransactionOperations.withoutTransaction(), positions);
    }

    private ExecutionRow pendingSell(ExecutionSource source, Instant pushedAt) {
        ExecutionRow row = new ExecutionRow(ID, SYMBOL, Action.SELL, source, new BigDecimal("10"),
                null, null, new BigDecimal("150"), ExecutionState.PENDING, pushedAt);
        when(store.find(ID)).thenReturn(Optional.of(row));
        return row;
    }

    private void held(boolean held) {
        when(positionStore.find(SYMBOL)).thenReturn(held
                ? Optional.of(new PaperPositionRow(SYMBOL, "US0378331005", Venue.US, new BigDecimal("10"),
                        new BigDecimal("145"), Ccy.USD, Instant.now().minusSeconds(86400)))
                : Optional.empty());
    }

    private ExecutionResult skip() {
        when(store.markSkipped(eq(ID), anyString(), any())).thenReturn(true);
        return service().skip(ID, "operator");
    }

    @Test
    void skippingAnExitWhileHeldSaysTheSharesRunWithoutAStop() {
        pendingSell(ExecutionSource.EXIT, Instant.now().minusSeconds(10));
        held(true);

        ExecutionResult result = skip();

        assertEquals(Outcome.SKIPPED, result.outcome());
        assertTrue(result.message().startsWith("Skipped."), result.message());
        assertTrue(result.message().contains("held without a stop"), result.message());
        assertTrue(result.message().contains(SYMBOL), result.message());
        assertEquals("operator", result.detail());
    }

    @Test
    void skippingAVerdictSellIsJustSkipped() {
        pendingSell(ExecutionSource.VERDICT, Instant.now().minusSeconds(10));
        held(true);

        assertEquals("Skipped.", skip().message());
    }

    @Test
    void skippingAnExitNoLongerHeldIsJustSkipped() {
        pendingSell(ExecutionSource.EXIT, Instant.now().minusSeconds(10));
        held(false);

        assertEquals("Skipped.", skip().message());
    }

    @Test
    void blankNoteGivesThePlainSkippedMessage() {
        assertEquals("Skipped.",
                new ExecutionResult(ID, Outcome.SKIPPED, ExecutionState.SKIPPED, null, "x", " ").message());
    }

    @Test
    void manualExitExpiringWhileHeldLogsAWarnNamingTheSymbol() {
        ExecutionRow row = pendingSell(ExecutionSource.EXIT, Instant.now().minus(Duration.ofHours(1)));
        when(store.findPending()).thenReturn(List.of(row));
        when(store.markExpired(eq(ID), any())).thenReturn(true);
        held(true);

        service().sweep();

        assertTrue(logs.list.stream().anyMatch(e -> e.getLevel() == Level.WARN
                        && e.getFormattedMessage().contains(SYMBOL)
                        && e.getFormattedMessage().contains("held without a stop")),
                () -> "no WARN naming " + SYMBOL + " in " + logs.list);
    }

    @Test
    void manualVerdictSellExpiringLogsNoWarn() {
        ExecutionRow row = pendingSell(ExecutionSource.VERDICT, Instant.now().minus(Duration.ofHours(1)));
        when(store.findPending()).thenReturn(List.of(row));
        when(store.markExpired(eq(ID), any())).thenReturn(true);
        held(true);

        service().sweep();

        assertTrue(logs.list.stream().noneMatch(e -> e.getLevel() == Level.WARN), () -> "WARN in " + logs.list);
    }
}
