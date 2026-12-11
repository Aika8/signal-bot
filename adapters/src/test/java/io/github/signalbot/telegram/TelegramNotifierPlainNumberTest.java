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

/** AUTO-20261210-13: the verdict line prints quantity and entry in plain form, never in exponent form. */
class TelegramNotifierPlainNumberTest {

    private static final String CHAT = "42";

    private final TelegramSender sender = mock(TelegramSender.class);
    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);
    private final TelegramNotifier notifier =
            new TelegramNotifier(bot, sender, new TelegramProperties(true, "token", "bot", CHAT));

    private static Verdict buy(BigDecimal quantity, BigDecimal entry) {
        return new Verdict("AAPL", Action.BUY, quantity, entry, new BigDecimal("185.00"), null, 0.7,
                "Breakout.", Instant.EPOCH);
    }

    private String sentText() throws TelegramApiException {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sender).send(eq(bot), eq(CHAT), text.capture());
        return text.getValue();
    }

    @Test
    void exponentFormQuantityAndEntryPrintPlain() throws TelegramApiException {
        notifier.send(buy(new BigDecimal("1E+2"), new BigDecimal("19E+1")), "REJECTED: no ATR");

        assertEquals("REJECTED — BUY AAPL not taken: no ATR\nBUY AAPL x100 @ 190\nconfidence: 0.7\nBreakout.",
                sentText());
    }

    @Test
    void trailingZerosAreKept() throws TelegramApiException {
        notifier.send(buy(new BigDecimal("50"), new BigDecimal("189.00")), null);

        assertEquals("BUY AAPL x50 @ 189.00\nconfidence: 0.7\nBreakout.", sentText());
    }
}
