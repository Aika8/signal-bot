package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** D-014: {@code deliver} says whether the message went out, so the budget alert can be tried again. */
class TelegramNotifierDeliverTest {

    private final TelegramSender sender = mock(TelegramSender.class);
    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);

    private TelegramNotifier notifier(String chat) {
        return new TelegramNotifier(bot, sender, new TelegramProperties(true, "token", "bot", chat));
    }

    @Test
    void aSentMessageLooksLikeAnAlert() throws TelegramApiException {
        assertTrue(notifier("42").deliver("Claude budget", "stopped"));
        verify(sender).send(eq(bot), eq("42"), eq("\u26a0\ufe0f Claude budget \u2014 stopped"));
    }

    @Test
    void aFailedSendOrAMissingChatIsNotDelivered() throws TelegramApiException {
        doThrow(new TelegramApiException("down")).when(sender).send(any(), any(), any());
        assertFalse(notifier("42").deliver("Claude budget", "stopped"));
        assertFalse(notifier("").deliver("Claude budget", "stopped"));
    }
}
