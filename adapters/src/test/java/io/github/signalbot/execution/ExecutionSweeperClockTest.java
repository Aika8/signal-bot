package io.github.signalbot.execution;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The MANUAL timeout edge with a fixed {@code Clock}: exact to the millisecond, no margins. */
class ExecutionSweeperClockTest {

    private static final Instant NOW = Instant.parse("2026-12-18T15:00:00Z");
    private static final Duration TIMEOUT = Duration.ofMinutes(30);
    private static final Duration AUTO_FILL_DELAY = Duration.ofSeconds(60);

    private final ExecutionStore store = mock(ExecutionStore.class);

    @SuppressWarnings("unchecked")
    private ExecutionSweeper sweeper() {
        ObjectProvider<ExecutionGateway> gateway = mock(ObjectProvider.class);
        ExecutionProperties props = new ExecutionProperties(ExecutionMode.MANUAL, TIMEOUT, AUTO_FILL_DELAY, 15000);
        ExecutionService service = new ExecutionService(store, mock(PaperWallet.class),
                gateway, props, new ExitGuard(), mock(PositionGuardStore.class),
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction(), null, null, null, null, null,
                Clock.fixed(NOW, ZoneOffset.UTC));
        return new ExecutionSweeper(service);
    }

    private void onlyPending(Instant pushedAt) {
        ExecutionRow row = new ExecutionRow(1L, "AAPL", Action.BUY, ExecutionSource.VERDICT, new BigDecimal("2"),
                new BigDecimal("140"), new BigDecimal("170"), new BigDecimal("150"), ExecutionState.PENDING, pushedAt);
        when(store.findPending()).thenReturn(List.of(row));
        when(store.markExpired(eq(1L), any())).thenReturn(true);
    }

    @Test
    void oneMillisecondBeforeTheTimeoutStaysPending() {
        onlyPending(NOW.minus(TIMEOUT).plusMillis(1));

        sweeper().sweep();

        verify(store, never()).markExpired(anyLong(), any());
    }

    @Test
    void exactlyAtTheTimeoutExpiresStampedWithTheClock() {
        onlyPending(NOW.minus(TIMEOUT));

        sweeper().sweep();

        verify(store).markExpired(1L, NOW);
    }

    @Test
    void oneMillisecondAfterTheTimeoutExpiresStampedWithTheClock() {
        onlyPending(NOW.minus(TIMEOUT).minusMillis(1));

        sweeper().sweep();

        verify(store).markExpired(1L, NOW);
    }
}
