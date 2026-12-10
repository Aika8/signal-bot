package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261207-3: {@code /portfolio} and {@code /pnl} reply with a warning whatever the failure, not only on a
 * feed failure; an unexpected failure shows only the exception's class name.
 */
class SignalBotCommandFailureTest {

    private final AccountQueryService accountQuery = mock(AccountQueryService.class);
    private final PaperStateFormatter formatter = mock(PaperStateFormatter.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final SignalBotTelegramBot bot = new SignalBotTelegramBot("token", "bot", accountQuery, formatter,
            sender, dailyPnl, mock(ExecutionService.class), new PortfolioProperties(PortfolioSource.PAPER, null));

    private void type(String text) {
        Message message = mock(Message.class);
        when(message.hasText()).thenReturn(true);
        when(message.getText()).thenReturn(text);
        when(message.getChatId()).thenReturn(42L);
        Update update = mock(Update.class);
        when(update.hasCallbackQuery()).thenReturn(false);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage()).thenReturn(message);
        bot.onUpdateReceived(update);
    }

    @Test
    void databaseFailureOnPortfolioGetsAnInternalErrorReply() throws Exception {
        when(accountQuery.snapshot()).thenThrow(new DataAccessResourceFailureException("db down"));

        type("/portfolio");

        verify(sender).send(bot, "42",
                "⚠️ /portfolio unavailable: internal error (DataAccessResourceFailureException); see the log");
    }

    @Test
    void unexpectedFailureOnPnlGetsAnInternalErrorReply() throws Exception {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenThrow(new IllegalStateException());

        type("/pnl");

        verify(sender).send(bot, "42",
                "⚠️ /pnl unavailable: internal error (IllegalStateException); see the log");
    }

    @Test
    void internalErrorReplyDoesNotCarryTheExceptionMessage() throws Exception {
        when(accountQuery.snapshot()).thenThrow(new IllegalStateException("jdbc:postgresql://secret-host/db"));

        type("/portfolio");

        verify(sender).send(eq(bot), eq("42"),
                eq("⚠️ /portfolio unavailable: internal error (IllegalStateException); see the log"));
    }

    @Test
    void sourceFailureKeepsTodaysText() throws Exception {
        when(accountQuery.snapshot()).thenThrow(new SourceFailureException("alpaca", "down"));

        type("/portfolio");

        verify(sender).send(bot, "42", "⚠️ /portfolio unavailable: alpaca: down");
    }
}
