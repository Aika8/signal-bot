package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** AUTO-20261201-11: a rejected verdict's message leads with REJECTED, not with the trade it refused. */
class TelegramNotifierRejectedFirstTest {

    private static final String CHAT = "42";
    private static final String REASON = "no ATR: price history failed (timeout)";

    private final TelegramSender sender = mock(TelegramSender.class);
    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);
    private final TelegramNotifier notifier =
            new TelegramNotifier(bot, sender, new TelegramProperties(true, "token", "bot", CHAT));

    private static Verdict verdict(Action action, String rationale) {
        return new Verdict("AAPL", action, new BigDecimal("50"), new BigDecimal("190.50"),
                new BigDecimal("185.00"), null, 0.7, rationale, Instant.EPOCH);
    }

    private List<String> sentTexts(int calls) throws TelegramApiException {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sender, times(calls)).send(eq(bot), eq(CHAT), text.capture());
        return text.getAllValues();
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void rejectedVerdictLeadsWithRejectedAndStatesTheReasonOnce() throws TelegramApiException {
        notifier.send(verdict(Action.BUY, "Breakout above resistance."), "REJECTED: " + REASON);

        String text = sentTexts(1).get(0);
        assertEquals("REJECTED — BUY AAPL not taken: " + REASON
                + "\nBUY AAPL x50 @ 190.50\nconfidence: 0.7\nBreakout above resistance.", text);
        assertEquals("REJECTED — BUY AAPL not taken: " + REASON, text.lines().findFirst().orElseThrow());
        assertEquals(1, occurrences(text, REASON));
        assertEquals(1, occurrences(text, "REJECTED"));
    }

    @Test
    void rejectedSellNamesTheSellAction() throws TelegramApiException {
        notifier.send(verdict(Action.SELL, "Lost the trend."), "REJECTED: no position");

        assertTrue(sentTexts(1).get(0).startsWith("REJECTED — SELL AAPL not taken: no position\nSELL AAPL x50"));
    }

    @Test
    void otherSummariesKeepTodaysText() throws TelegramApiException {
        notifier.send(verdict(Action.BUY, "Breakout above resistance."), "ATR 2.1");
        notifier.send(verdict(Action.HOLD, "Wait."), "HOLD");
        notifier.send(verdict(Action.BUY, "No context."), null);

        assertEquals(List.of(
                "BUY AAPL x50 @ 190.50\nconfidence: 0.7\nBreakout above resistance.\nATR 2.1",
                "HOLD AAPL x50 @ 190.50\nconfidence: 0.7\nWait.\nHOLD",
                "BUY AAPL x50 @ 190.50\nconfidence: 0.7\nNo context."), sentTexts(3));
    }

    @Test
    void longRejectedVerdictHasRejectedAtTheStartOfPartOne() throws TelegramApiException {
        String rationale = "r".repeat(6_000);

        notifier.send(verdict(Action.BUY, rationale), "REJECTED: " + REASON);

        List<String> sent = sentTexts(2);
        assertTrue(sent.get(0).startsWith("REJECTED — BUY AAPL not taken: " + REASON + "\n"),
                sent.get(0).substring(0, 60));
        String joined = String.join("", sent);
        assertEquals(1, occurrences(joined, REASON));
        assertTrue(joined.endsWith(rationale));
    }
}
