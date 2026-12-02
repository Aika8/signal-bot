package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** AUTO-20261201-12: an exit alert or a HOLD drops the " x0" quantity, and a summary equal to the rationale is not repeated. */
class TelegramNotifierExitAlertTest {

    private static final String CHAT = "42";

    private final TelegramSender sender = mock(TelegramSender.class);
    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);
    private final TelegramNotifier notifier =
            new TelegramNotifier(bot, sender, new TelegramProperties(true, "token", "bot", CHAT));

    private String sentText() throws TelegramApiException {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sender).send(eq(bot), eq(CHAT), text.capture());
        return text.getValue();
    }

    @Test
    void exitAlertHasNoZeroQuantityAndItsLineOnce() throws TelegramApiException {
        String message = "SELL AAPL now — EXIT_STOP hit at 182.40";
        Verdict alert = new Verdict("AAPL", Action.SELL, BigDecimal.ZERO, new BigDecimal("182.40"),
                null, null, 1.0, message, Instant.EPOCH);

        notifier.send(alert, message);

        assertEquals("SELL AAPL @ 182.40\nconfidence: 1.0\n" + message, sentText());
    }

    @Test
    void summaryEqualToTheRationaleAfterStripIsNotRepeated() throws TelegramApiException {
        Verdict alert = new Verdict("AAPL", Action.SELL, BigDecimal.ZERO, new BigDecimal("182.40"),
                null, null, 1.0, "Exit now.", Instant.EPOCH);

        notifier.send(alert, "  Exit now.\n");

        assertEquals("SELL AAPL @ 182.40\nconfidence: 1.0\nExit now.", sentText());
    }

    @Test
    void holdWithZeroQuantityHasNoX0() throws TelegramApiException {
        Verdict hold = new Verdict("MSFT", Action.HOLD, new BigDecimal("0.00"), null,
                null, null, 0.4, "No edge.", Instant.EPOCH);

        notifier.send(hold, "ATR 1.2");

        assertEquals("HOLD MSFT\nconfidence: 0.4\nNo edge.\nATR 1.2", sentText());
    }

    @Test
    void holdWithNullQuantityHasNoQuantity() throws TelegramApiException {
        Verdict hold = new Verdict("MSFT", Action.HOLD, null, null, null, null, 0.4, "No edge.", Instant.EPOCH);

        notifier.send(hold, null);

        assertEquals("HOLD MSFT\nconfidence: 0.4\nNo edge.", sentText());
    }

    @Test
    void verdictWithQuantityThreeIsFormattedAsBefore() throws TelegramApiException {
        Verdict buy = new Verdict("AAPL", Action.BUY, new BigDecimal("3"), new BigDecimal("190.50"),
                new BigDecimal("185.00"), null, 0.7, "Breakout above resistance.", Instant.EPOCH);

        notifier.send(buy, "ATR 2.1");

        assertEquals("BUY AAPL x3 @ 190.50\nconfidence: 0.7\nBreakout above resistance.\nATR 2.1", sentText());
    }
}
