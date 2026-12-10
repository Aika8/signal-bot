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
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.math.BigDecimal;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO-20261207-2: /portfolio and /pnl still answer while an execution awaits its fill price. */
class SignalBotCommandWhileAwaitingTest {

    private static final long CHAT = 42L;
    private static final String CHAT_ID = "42";
    private static final long EXEC = 7L;

    private final AccountQueryService accountQuery = mock(AccountQueryService.class);
    private final PaperStateFormatter formatter = mock(PaperStateFormatter.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final ExecutionService executionService = mock(ExecutionService.class);
    private SignalBotTelegramBot bot;

    @BeforeEach
    void setUp() throws Exception {
        bot = spy(new SignalBotTelegramBot("token", "bot", accountQuery, formatter, sender, dailyPnl,
                executionService, new PortfolioProperties(PortfolioSource.PAPER, null)));
        // No live Telegram call: answering the button press is stubbed.
        doReturn(true).when(bot).execute(any(AnswerCallbackQuery.class));
        when(formatter.format(any())).thenReturn("PORTFOLIO TEXT");
        when(formatter.formatPnl(any(), any())).thenReturn("PNL TEXT");
        when(dailyPnl.realizedOn(any())).thenReturn(BigDecimal.ZERO);
        when(executionService.state(EXEC)).thenReturn(Optional.of(ExecutionState.PENDING));
        when(executionService.fill(anyLong(), any())).thenAnswer(inv -> new ExecutionResult(
                inv.getArgument(0), ExecutionResult.Outcome.FILLED, ExecutionState.FILLED, inv.getArgument(1), null));
        when(executionService.fillAtLastPrice(anyLong())).thenAnswer(inv -> new ExecutionResult(
                inv.getArgument(0), ExecutionResult.Outcome.FILLED, ExecutionState.FILLED,
                new BigDecimal("150"), null));
    }

    @Test
    void portfolioCommandAnswersAndThePriceIsStillAwaited() throws Exception {
        pressExecuted();

        text("/portfolio");

        verify(sender).send(bot, CHAT_ID, "Source: PAPER\nPORTFOLIO TEXT");
        verify(sender, never()).send(any(), anyString(), contains("Invalid price"));
        verify(executionService, never()).fill(anyLong(), any());
        verify(executionService, never()).fillAtLastPrice(anyLong());

        text("151.5");

        verify(executionService).fill(EXEC, new BigDecimal("151.5"));
    }

    @Test
    void pnlCommandAnswersAndOkStillFillsAtLastPrice() throws Exception {
        pressExecuted();

        text("/pnl");

        verify(sender).send(bot, CHAT_ID, "PNL TEXT");
        verify(executionService, never()).fill(anyLong(), any());
        verify(executionService, never()).fillAtLastPrice(anyLong());

        text("ok");

        verify(executionService).fillAtLastPrice(EXEC);
    }

    @Test
    void numberFillsDirectlyAsBefore() throws Exception {
        pressExecuted();

        text("151.5");

        verify(executionService).fill(EXEC, new BigDecimal("151.5"));
        verify(sender).send(eq(bot), eq(CHAT_ID), eq("Filled at 151.5."));
    }

    @Test
    void nonCommandGarbageIsStillAnInvalidPrice() throws Exception {
        pressExecuted();

        text("abc");

        verify(sender).send(eq(bot), eq(CHAT_ID), contains("Invalid price"));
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
