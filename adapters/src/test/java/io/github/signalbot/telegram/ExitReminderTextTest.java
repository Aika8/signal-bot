package io.github.signalbot.telegram;

import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.execution.ExecutionMode;
import io.github.signalbot.persistence.ExecutionStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;

import java.math.BigDecimal;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** D-013: what the reminder of an unconfirmed exit says, and that it carries the buttons of the first prompt. */
class ExitReminderTextTest {

    private static final BigDecimal QTY = new BigDecimal("7");

    @Test
    void saysHowLongAndThatThereIsNoStop() {
        assertEquals("""
                REMINDER: exit of AAPL not confirmed for 40 min. The shares are held without a stop until you answer.
                Last price 88.10
                SELL AAPL x7 (ref 89) — confirm?""",
                ExecutionPromptFormatter.exitReminder("AAPL", Action.SELL, QTY, new BigDecimal("89"),
                        new BigDecimal("88.1"), Duration.ofMinutes(40)));
    }

    @Test
    void anUnknownPriceIsSaid() {
        assertTrue(ExecutionPromptFormatter.exitReminder("AAPL", Action.SELL, QTY, new BigDecimal("89"), null,
                Duration.ofMinutes(10)).contains("Last price not available"));
    }

    @Test
    void theReminderHasTheSameButtons() throws Exception {
        TelegramSender sender = mock(TelegramSender.class);
        TelegramExecutionGateway gateway = new TelegramExecutionGateway(mock(SignalBotTelegramBot.class), sender,
                new TelegramProperties(true, "token", "bot", "42"), mock(ExecutionStore.class));

        gateway.remindExit(7L, "AAPL", Action.SELL, QTY, new BigDecimal("89"), null, Duration.ofMinutes(10));

        ArgumentCaptor<InlineKeyboardMarkup> markup = ArgumentCaptor.forClass(InlineKeyboardMarkup.class);
        verify(sender).sendMarkup(any(), eq("42"), any(), markup.capture());
        assertEquals("exec:FILL:7", markup.getValue().getKeyboard().get(0).get(0).getCallbackData());
        assertEquals("exec:SKIP:7", markup.getValue().getKeyboard().get(0).get(1).getCallbackData());
    }

    @Test
    void theIntervalMustBePositiveAndDefaultsToTenMinutes() {
        assertEquals(Duration.ofMinutes(10), new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30),
                Duration.ZERO, 1).exitReminder());
        assertThrows(IllegalArgumentException.class, () -> new ExecutionProperties(ExecutionMode.MANUAL,
                Duration.ofMinutes(30), Duration.ZERO, 1, Duration.ZERO));
    }
}
