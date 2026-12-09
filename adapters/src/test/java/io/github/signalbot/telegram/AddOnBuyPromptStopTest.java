package io.github.signalbot.telegram;

import io.github.signalbot.application.risk.StopSource;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.execution.SizingInfo;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261203-2: the prompt of an add-on BUY shows the held position's higher stop that the fill keeps
 * ({@code StopNeverLowered}), so the operator confirms the stop the guard will watch.
 */
class AddOnBuyPromptStopTest {

    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final ExecutionStore store = mock(ExecutionStore.class);
    private final PositionGuardStore guards = mock(PositionGuardStore.class);
    private final TelegramProperties props = new TelegramProperties(true, "token", "bot", "42");

    private static SizingInfo sizing() {
        return new SizingInfo(StopSource.CLAUDE, null, new BigDecimal("3.70"),
                new BigDecimal("7.6"), new BigDecimal("12500"), new BigDecimal("10"));
    }

    private static StoredGuard guard(String symbol, String stop) {
        return new StoredGuard(symbol, new BigDecimal(stop), null, null, null, false, null);
    }

    private void buyRow(long id, String stop) {
        when(store.find(id)).thenReturn(Optional.of(new ExecutionRow(id, "AAPL", Action.BUY,
                ExecutionSource.VERDICT, new BigDecimal("7"), stop == null ? null : new BigDecimal(stop), null,
                new BigDecimal("190.00"), ExecutionState.PENDING, Instant.now(), sizing())));
    }

    private String sent(TelegramExecutionGateway gateway, long id, Action action) throws Exception {
        gateway.promptExecution(id, "AAPL", action, new BigDecimal("7"), new BigDecimal("190.00"));
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sender).sendMarkup(eq(bot), eq("42"), text.capture(), any());
        return text.getValue();
    }

    private String sent(long id, Action action) throws Exception {
        return sent(new TelegramExecutionGateway(bot, sender, props, store, guards), id, action);
    }

    @Test
    void higherStoredStopIsShownAsTheKeptStop() throws Exception {
        buyRow(21L, "182.40");
        when(guards.findAllGuards()).thenReturn(List.of(guard("MSFT", "500.00"), guard("AAPL", "185.00")));

        String text = sent(21L, Action.BUY);

        assertTrue(text.contains("\nStop 182.40 (CLAUDE)\nKept stop 185.00 (held position; new stop 182.40)\n"),
                text);
        assertTrue(text.contains("\n1R = 12 500 ₸ (qty 7)\n"), text);
    }

    @Test
    void missingNewStopShowsNone() throws Exception {
        buyRow(22L, null);
        when(guards.findAllGuards()).thenReturn(List.of(guard("AAPL", "185.00")));

        assertTrue(sent(22L, Action.BUY).contains("\nKept stop 185.00 (held position; new stop none)"));
    }

    @Test
    void withoutStoredGuardThePromptIsUnchanged() throws Exception {
        buyRow(23L, "182.40");
        when(guards.findAllGuards()).thenReturn(List.of());

        assertEquals(unchangedPrompt(), sent(23L, Action.BUY));
    }

    @Test
    void lowerStoredStopLeavesThePromptUnchanged() throws Exception {
        buyRow(24L, "182.40");
        when(guards.findAllGuards()).thenReturn(List.of(guard("AAPL", "170.00")));

        assertEquals(unchangedPrompt(), sent(24L, Action.BUY));
    }

    @Test
    void unreadableGuardsLeaveThePromptUnchanged() throws Exception {
        buyRow(25L, "182.40");
        when(guards.findAllGuards()).thenThrow(new IllegalStateException("db down"));

        assertEquals(unchangedPrompt(), sent(25L, Action.BUY));
    }

    @Test
    void sellPromptDoesNotReadTheGuards() throws Exception {
        when(store.find(26L)).thenReturn(Optional.of(new ExecutionRow(26L, "AAPL", Action.SELL,
                ExecutionSource.EXIT, new BigDecimal("7"), null, null, new BigDecimal("190.00"),
                ExecutionState.PENDING, Instant.now())));

        String text = sent(26L, Action.SELL);

        assertEquals("SELL AAPL x7 (ref 190.00) — confirm?", text);
        verify(guards, never()).findAllGuards();
    }

    @Test
    void fourArgumentGatewayKnowsNoGuard() throws Exception {
        buyRow(27L, "182.40");

        String text = sent(new TelegramExecutionGateway(bot, sender, props, store), 27L, Action.BUY);

        assertFalse(text.contains("Kept stop"), text);
        assertEquals(unchangedPrompt(), text);
    }

    @Test
    void formatterWithoutSizingStillShowsTheKeptStop() {
        String text = ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"),
                new BigDecimal("190.00"), new BigDecimal("182.40"), null, null, new BigDecimal("185"));

        assertEquals("BUY AAPL x7 (ref 190.00) — confirm?\nKept stop 185.00 (held position; new stop 182.40)", text);
    }

    private static String unchangedPrompt() {
        return ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"), new BigDecimal("190.00"),
                new BigDecimal("182.40"), sizing(), null);
    }
}
