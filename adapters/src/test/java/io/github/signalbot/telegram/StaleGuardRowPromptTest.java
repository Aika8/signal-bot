package io.github.signalbot.telegram;

import io.github.signalbot.application.risk.StopSource;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.execution.SizingInfo;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261220-15: a stored guard row of a symbol the position store holds no shares of (a row that outlived its
 * position) is not "the held position". The fill ignores it ({@code ExecutionService.guardsOfHeld}) and arms the
 * BUY's own stop, so the BUY prompt shows that stop and no kept stop.
 */
class StaleGuardRowPromptTest {

    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PositionGuardStore guards = mock(PositionGuardStore.class);
    private final PositionStore positionStore = mock(PositionStore.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<PositionStore> positions = mock(ObjectProvider.class);
    private final TelegramProperties props = new TelegramProperties(true, "token", "bot", "42");

    @BeforeEach
    void setUp() {
        when(positions.getIfAvailable()).thenReturn(positionStore);
        when(store.find(31L)).thenReturn(Optional.of(new ExecutionRow(31L, "AAPL", Action.BUY,
                ExecutionSource.VERDICT, new BigDecimal("7"), new BigDecimal("182.40"), null,
                new BigDecimal("190.00"), ExecutionState.PENDING, Instant.now(), sizing())));
        when(guards.findAllGuards()).thenReturn(List.of(
                new StoredGuard("AAPL", new BigDecimal("185.00"), null, null, null, false, null)));
    }

    private static SizingInfo sizing() {
        return new SizingInfo(StopSource.CLAUDE, null, new BigDecimal("3.70"),
                new BigDecimal("7.6"), new BigDecimal("12500"), new BigDecimal("10"));
    }

    private static PaperPositionRow position(String quantity) {
        return new PaperPositionRow("AAPL", "US0378331005", Venue.US, new BigDecimal(quantity),
                new BigDecimal("180.00"), Ccy.USD, Instant.parse("2026-12-01T15:00:00Z"));
    }

    private String sent(TelegramExecutionGateway gateway) throws Exception {
        gateway.promptExecution(31L, "AAPL", Action.BUY, new BigDecimal("7"), new BigDecimal("190.00"));
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sender).sendMarkup(eq(bot), eq("42"), text.capture(), any());
        return text.getValue();
    }

    private String sent() throws Exception {
        return sent(new TelegramExecutionGateway(bot, sender, props, store, guards, positions));
    }

    private static String ownStopPrompt() {
        return ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"), new BigDecimal("190.00"),
                new BigDecimal("182.40"), sizing(), null);
    }

    @Test
    void guardRowWithoutPositionShowsTheBuysOwnStop() throws Exception {
        when(positionStore.find("AAPL")).thenReturn(Optional.empty());

        String text = sent();

        assertFalse(text.contains("Kept stop"), text);
        assertTrue(text.contains("\nStop 182.40 (CLAUDE)\n"), text);
        assertEquals(ownStopPrompt(), text);
    }

    @Test
    void guardRowOfAZeroPositionShowsTheBuysOwnStop() throws Exception {
        when(positionStore.find("AAPL")).thenReturn(Optional.of(position("0")));

        assertEquals(ownStopPrompt(), sent());
    }

    @Test
    void heldPositionStillShowsTheKeptStop() throws Exception {
        when(positionStore.find("AAPL")).thenReturn(Optional.of(position("5")));

        assertTrue(sent().contains("\nStop 182.40 (CLAUDE)\nKept stop 185.00 (held position; new stop 182.40)\n"));
    }

    @Test
    void unreadablePositionLeavesThePromptWithoutTheKeptStop() throws Exception {
        when(positionStore.find("AAPL")).thenThrow(new IllegalStateException("db down"));

        assertEquals(ownStopPrompt(), sent());
    }

    @Test
    void withoutAPositionStoreEveryGuardCountsAsHeld() throws Exception {
        when(positions.getIfAvailable()).thenReturn(null);

        assertTrue(sent().contains("\nKept stop 185.00 (held position; new stop 182.40)\n"));
    }
}
