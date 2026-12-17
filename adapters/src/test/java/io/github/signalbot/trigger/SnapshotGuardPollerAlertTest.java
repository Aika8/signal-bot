package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.Notifier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO-20261217-20: an armed stop the poller cannot check is reported to the operator once per outage. */
class SnapshotGuardPollerAlertTest {

    private final ExitGuard exitGuard = new ExitGuard();
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final ExitGuardHandler exitHandler = mock(ExitGuardHandler.class);
    private final TrailingStateWriter trailingWriter = mock(TrailingStateWriter.class);
    private final Notifier notifier = mock(Notifier.class);

    @SuppressWarnings("unchecked")
    private SnapshotGuardPoller poller() {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notifier);
        return new SnapshotGuardPoller(exitGuard, assembler, exitHandler, trailingWriter, provider);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static PriceSnapshot priced(String symbol) {
        return new PriceSnapshot(symbol, bd("150"), bd("149"), Instant.parse("2026-12-17T15:00:00Z"));
    }

    @Test
    void threeNullSnapshotsInARowAlertExactlyOnce() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        when(assembler.snapshot("AAPL")).thenReturn(null);
        SnapshotGuardPoller poller = poller();

        poller.poll();
        poller.poll();
        poller.poll();

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(notifier, times(1)).alert(eq("AAPL"), text.capture());
        assertTrue(text.getValue().contains("stop of AAPL is not being checked"), text.getValue());
    }

    @Test
    void aPriceEndsTheOutageSoTheNextNullAlertsAgain() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        when(assembler.snapshot("AAPL")).thenReturn(null, priced("AAPL"), null);
        SnapshotGuardPoller poller = poller();

        poller.poll();
        poller.poll();
        poller.poll();

        verify(notifier, times(2)).alert(eq("AAPL"), anyString());
    }

    @Test
    void aSnapshotWithoutALastPriceAlerts() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        when(assembler.snapshot("AAPL")).thenReturn(new PriceSnapshot("AAPL", null, bd("149"), null));

        poller().poll();

        verify(notifier).alert(eq("AAPL"), anyString());
    }

    @Test
    void aFailingSnapshotAlertsOnce() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        when(assembler.snapshot("AAPL")).thenThrow(new IllegalStateException("feed down"));
        SnapshotGuardPoller poller = poller();

        poller.poll();
        poller.poll();

        verify(notifier, times(1)).alert(eq("AAPL"), anyString());
    }

    @Test
    void aPollWithAPriceNeverAlerts() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        when(assembler.snapshot("AAPL")).thenReturn(priced("AAPL"));
        SnapshotGuardPoller poller = poller();

        poller.poll();
        poller.poll();

        verify(notifier, never()).alert(anyString(), anyString());
        verify(trailingWriter, times(2)).afterPrice("AAPL");
    }

    @Test
    void aDisarmedSymbolIsForgottenSoReArmingAlertsAgain() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        when(assembler.snapshot("AAPL")).thenReturn(null);
        SnapshotGuardPoller poller = poller();

        poller.poll();
        exitGuard.disarm("AAPL");
        poller.poll();
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        poller.poll();

        verify(notifier, times(2)).alert(eq("AAPL"), anyString());
    }

    @Test
    void aFailingAlertDoesNotStopTheOtherSymbols() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        exitGuard.arm("MSFT", bd("300"), bd("500"));
        when(assembler.snapshot("AAPL")).thenReturn(null);
        when(assembler.snapshot("MSFT")).thenReturn(priced("MSFT"));
        doThrow(new IllegalStateException("telegram down")).when(notifier).alert(eq("AAPL"), anyString());

        assertDoesNotThrow(() -> poller().poll());

        verify(trailingWriter).afterPrice("MSFT");
    }

    @Test
    void theFourArgumentConstructorNeverAlerts() {
        exitGuard.arm("AAPL", bd("100"), bd("200"));
        when(assembler.snapshot("AAPL")).thenReturn(null);

        assertDoesNotThrow(() -> new SnapshotGuardPoller(exitGuard, assembler, exitHandler, trailingWriter).poll());

        verify(notifier, never()).alert(anyString(), anyString());
    }
}
