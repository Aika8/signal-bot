package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.execution.ExecutionResult;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261210-19: a failure while filling (typed price or 'ok') or on the FILL/SKIP buttons gets a reply with
 * the exception's class name only, is logged at ERROR with the stack trace, and a failed fill keeps the question.
 */
class SignalBotFillFailureTest {

    private static final long CHAT = 42L;
    private static final String CHAT_ID = "42";
    private static final long EXEC = 7L;

    private final TelegramSender sender = mock(TelegramSender.class);
    private final ExecutionService executionService = mock(ExecutionService.class);
    private final Logger botLogger = (Logger) LoggerFactory.getLogger(SignalBotTelegramBot.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private SignalBotTelegramBot bot;

    @BeforeEach
    void setUp() throws Exception {
        bot = spy(new SignalBotTelegramBot("token", "bot", mock(AccountQueryService.class),
                mock(PaperStateFormatter.class), sender, mock(DailyPnlStore.class), executionService,
                new PortfolioProperties(PortfolioSource.PAPER, null)));
        // No live Telegram call: answering the button press is stubbed.
        doReturn(true).when(bot).execute(any(AnswerCallbackQuery.class));
        when(executionService.state(EXEC)).thenReturn(Optional.of(ExecutionState.PENDING));
        logs.start();
        botLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        botLogger.detachAppender(logs);
    }

    @Test
    void databaseFailureOnTypedPriceGetsAnInternalErrorReplyAndAnErrorLogWithStackTrace() throws Exception {
        when(executionService.fill(EXEC, new BigDecimal("151.5")))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        press("FILL");

        text("151.5");

        verify(sender).send(bot, CHAT_ID,
                "⚠️ fill unavailable: internal error (DataAccessResourceFailureException); see the log");
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getThrowableProxy()).isNotNull();
            assertThat(event.getThrowableProxy().getClassName())
                    .isEqualTo(DataAccessResourceFailureException.class.getName());
        });
    }

    @Test
    void replyDoesNotCarryTheExceptionMessage() throws Exception {
        when(executionService.fill(EXEC, new BigDecimal("151.5")))
                .thenThrow(new IllegalStateException("jdbc:postgresql://secret-host/db"));
        press("FILL");

        text("151.5");

        verify(sender, never()).send(any(), anyString(), contains("secret-host"));
        verify(sender).send(bot, CHAT_ID, "⚠️ fill unavailable: internal error (IllegalStateException); see the log");
    }

    @Test
    void failedFillKeepsThePendingQuestionSoTheOperatorCanRetry() throws Exception {
        when(executionService.fill(EXEC, new BigDecimal("151.5")))
                .thenThrow(new DataAccessResourceFailureException("db down"))
                .thenReturn(new ExecutionResult(EXEC, ExecutionResult.Outcome.FILLED, ExecutionState.FILLED,
                        new BigDecimal("151.5"), null));
        press("FILL");

        text("151.5");
        text("151.5");

        verify(executionService, times(2)).fill(EXEC, new BigDecimal("151.5"));
        verify(sender).send(bot, CHAT_ID, "Filled at 151.5.");
    }

    @Test
    void failureOnOkAtLastPriceGetsAnInternalErrorReplyAndKeepsTheQuestion() throws Exception {
        when(executionService.fillAtLastPrice(EXEC))
                .thenThrow(new DataAccessResourceFailureException("db down"))
                .thenReturn(new ExecutionResult(EXEC, ExecutionResult.Outcome.FILLED, ExecutionState.FILLED,
                        new BigDecimal("150"), null));
        press("FILL");

        text("ok");
        text("ok");

        verify(sender).send(bot, CHAT_ID,
                "⚠️ fill unavailable: internal error (DataAccessResourceFailureException); see the log");
        verify(executionService, times(2)).fillAtLastPrice(EXEC);
    }

    @Test
    void failureOnTheFillButtonGetsAnInternalErrorReply() throws Exception {
        when(executionService.state(EXEC)).thenThrow(new DataAccessResourceFailureException("db down"));

        press("FILL");

        verify(sender).send(bot, CHAT_ID,
                "⚠️ fill unavailable: internal error (DataAccessResourceFailureException); see the log");
    }

    @Test
    void failureOnTheSkipButtonGetsAnInternalErrorReply() throws Exception {
        when(executionService.skip(EXEC, "skipped via Telegram"))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        press("SKIP");

        verify(sender).send(bot, CHAT_ID,
                "⚠️ skip unavailable: internal error (DataAccessResourceFailureException); see the log");
    }

    @Test
    void invalidAndNonPositivePricesKeepTheirReplies() throws Exception {
        press("FILL");

        text("abc");
        text("-1");

        verify(sender).send(bot, CHAT_ID, "Invalid price. Reply with a number, or 'ok' for last price.");
        verify(sender).send(bot, CHAT_ID, "Price must be positive. Reply with a number, or 'ok' for last price.");
        verify(executionService, never()).fill(EXEC, new BigDecimal("-1"));
    }

    private void press(String action) {
        Message message = mock(Message.class);
        when(message.getChatId()).thenReturn(CHAT);
        CallbackQuery query = mock(CallbackQuery.class);
        when(query.getMessage()).thenReturn(message);
        when(query.getData()).thenReturn("exec:" + action + ":" + EXEC);
        when(query.getId()).thenReturn("cb-1");
        Update update = mock(Update.class);
        when(update.hasCallbackQuery()).thenReturn(true);
        when(update.getCallbackQuery()).thenReturn(query);
        bot.onUpdateReceived(update);
    }

    private void text(String text) {
        Message message = mock(Message.class);
        when(message.getChatId()).thenReturn(CHAT);
        when(message.hasText()).thenReturn(true);
        when(message.getText()).thenReturn(text);
        Update update = mock(Update.class);
        when(update.hasCallbackQuery()).thenReturn(false);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage()).thenReturn(message);
        bot.onUpdateReceived(update);
    }
}
