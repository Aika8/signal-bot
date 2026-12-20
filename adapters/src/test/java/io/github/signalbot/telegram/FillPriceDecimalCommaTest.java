package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.execution.ExecutionResult;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.math.BigDecimal;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO-20261201-18: a fill price typed with a decimal comma is accepted; nothing else changes. */
class FillPriceDecimalCommaTest {

    private static final long CHAT = 42L;
    private static final String CHAT_ID = "42";
    private static final long EXEC = 7L;

    private final TelegramSender sender = mock(TelegramSender.class);
    private final ExecutionService executionService = mock(ExecutionService.class);
    private SignalBotTelegramBot bot;

    @BeforeEach
    void setUp() throws Exception {
        bot = spy(new SignalBotTelegramBot("token", "bot", mock(AccountQueryService.class),
                mock(PaperStateFormatter.class), sender, mock(DailyPnlStore.class), executionService,
                new PortfolioProperties(PortfolioSource.PAPER, null)));
        // No live Telegram call: answering the button press is stubbed.
        doReturn(true).when(bot).execute(any(AnswerCallbackQuery.class));
        when(executionService.state(EXEC)).thenReturn(Optional.of(ExecutionState.PENDING));
        when(executionService.fill(anyLong(), any())).thenAnswer(inv -> new ExecutionResult(
                inv.getArgument(0), ExecutionResult.Outcome.FILLED, ExecutionState.FILLED, inv.getArgument(1), null));
    }

    @Test
    void decimalCommaFillsAtThatPrice() throws Exception {
        pressExecuted();

        text("182,40");

        verify(executionService).fill(EXEC, new BigDecimal("182.40"));
        verify(sender, never()).send(any(), any(), contains("Invalid price"));
    }

    @Test
    void decimalPointStillFills() throws Exception {
        pressExecuted();

        text("182.40");

        verify(executionService).fill(EXEC, new BigDecimal("182.40"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1,234.5", "1.234,5", "abc", "1,2,3"})
    void anythingElseIsStillAnInvalidPrice(String reply) throws Exception {
        pressExecuted();

        text(reply);

        verify(sender).send(eq(bot), eq(CHAT_ID), contains("Invalid price"));
        verify(executionService, never()).fill(anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "0,0", "-1,5"})
    void zeroOrNegativeIsStillRejected(String reply) throws Exception {
        pressExecuted();

        text(reply);

        verify(sender).send(eq(bot), eq(CHAT_ID), contains("Price must be positive"));
        verify(executionService, never()).fill(anyLong(), any());
    }

    private void pressExecuted() {
        Message message = mock(Message.class);
        when(message.getChatId()).thenReturn(CHAT);
        CallbackQuery query = mock(CallbackQuery.class);
        when(query.getMessage()).thenReturn(message);
        when(query.getData()).thenReturn("exec:FILL:" + EXEC);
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
