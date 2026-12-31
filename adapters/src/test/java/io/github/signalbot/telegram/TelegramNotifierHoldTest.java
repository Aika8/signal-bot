package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** D-015: a HOLD is not pushed when {@code hold-messages} is off; everything else still is. */
class TelegramNotifierHoldTest {

    private final TelegramSender sender = mock(TelegramSender.class);

    private TelegramNotifier notifier(boolean holdMessages) {
        return new TelegramNotifier(mock(SignalBotTelegramBot.class), sender,
                new TelegramProperties(true, "token", "bot", "42", holdMessages));
    }

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, BigDecimal.ONE, null, null, null, 0.5, "because", Instant.now());
    }

    @Test
    void aHoldIsNotPushed() {
        notifier(false).send(verdict(Action.HOLD), "HOLD");

        verifyNoInteractions(sender);
    }

    @Test
    void aHoldIsPushedWhenSwitchedOn() throws Exception {
        notifier(true).send(verdict(Action.HOLD), "HOLD");

        verify(sender).send(any(), eq("42"), contains("HOLD AAPL"));
    }

    @Test
    void aSellAndAnAlertAreStillPushed() throws Exception {
        notifier(false).send(verdict(Action.SELL), "SELL AAPL now");
        notifier(false).alert("AAPL", "NO VERDICT");

        verify(sender).send(any(), eq("42"), contains("SELL AAPL"));
        verify(sender).send(any(), eq("42"), contains("NO VERDICT"));
    }
}
