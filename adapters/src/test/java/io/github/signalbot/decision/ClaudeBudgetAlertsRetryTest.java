package io.github.signalbot.decision;

import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.persistence.ClaudeCallStore;
import io.github.signalbot.persistence.ClaudeCallStore.Limit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-014: a cap message that did not go out is sent later, without waiting for another refusal. */
class ClaudeBudgetAlertsRetryTest {

    private final ClaudeCallStore store = mock(ClaudeCallStore.class);
    private final Notifier notifier = mock(Notifier.class);
    private ClaudeBudgetAlerts alerts;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void wire() {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notifier);
        alerts = new ClaudeBudgetAlerts(store, provider);
    }

    private void reached() {
        alerts.reached(ClaudeBucket.SIGNALS, "2026-12-28", Limit.CAP, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
                new BigDecimal("0.10"));
    }

    @Test
    void aFailedMessageIsRepeatedUntilItGoesOutAndThenNoMore() {
        when(notifier.deliver(any(), any())).thenReturn(false).thenThrow(new IllegalStateException("offline"))
                .thenReturn(true);
        reached();
        alerts.retryUnsent();
        verify(store, never()).markTold(any(), any(), any(), any());

        alerts.retryUnsent();
        alerts.retryUnsent();

        verify(notifier, times(3)).deliver(eq("Claude budget"), contains("daily cap reached"));
        verify(store).markTold("SIGNALS", "2026-12-28", Limit.CAP, BigDecimal.ONE);
    }

    @Test
    void aMessageThatWentOutIsNotRepeated() {
        when(notifier.deliver(any(), any())).thenReturn(true);
        reached();
        alerts.retryUnsent();

        verify(notifier, times(1)).deliver(any(), any());
    }
}
