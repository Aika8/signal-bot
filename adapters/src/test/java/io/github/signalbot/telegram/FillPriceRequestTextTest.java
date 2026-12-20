package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.application.trigger.TriggerSettings;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.execution.ExecutionGateway;
import io.github.signalbot.execution.ExecutionMode;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.trigger.ContextAssembler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionOperations;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261201-17: pressing Executed asks for the fill price naming the trade and the currency; an execution that
 * cannot be described keeps the old question. Built on a real {@link ExecutionService} over a mocked store, so
 * {@code describe} is exercised too; no Telegram call is made.
 */
class FillPriceRequestTextTest {

    private static final long CHAT = 42L;
    private static final String CHAT_ID = "42";
    private static final long EXEC = 7L;

    private final ExecutionStore store = mock(ExecutionStore.class);
    private final TelegramSender sender = mock(TelegramSender.class);

    @Test
    void namesTheTradeAndTheCurrency() throws Exception {
        when(store.find(EXEC)).thenReturn(Optional.of(row("AAPL", new BigDecimal("5"), new BigDecimal("190.50"))));
        SignalBotTelegramBot bot = bot();

        pressExecuted(bot);

        verify(sender).send(bot, CHAT_ID,
                "Reply with the fill price in USD for BUY AAPL x5 (ref 190.50), or 'ok' for last price.");
    }

    @Test
    void withoutAReferencePriceFallsBackToTheOldText() throws Exception {
        when(store.find(EXEC)).thenReturn(Optional.of(row("AAPL", new BigDecimal("5"), null)));
        SignalBotTelegramBot bot = bot();

        pressExecuted(bot);

        verify(sender).send(bot, CHAT_ID, "Reply with the fill price, or 'ok' for last price.");
    }

    @Test
    void describeIsEmptyForAMissingExecution() {
        when(store.find(EXEC)).thenReturn(Optional.empty());

        assertEquals(Optional.empty(), service().describe(EXEC));
    }

    private static ExecutionRow row(String symbol, BigDecimal qty, BigDecimal ref) {
        return new ExecutionRow(EXEC, symbol, Action.BUY, ExecutionSource.VERDICT, qty, new BigDecimal("180"),
                new BigDecimal("210"), ref, ExecutionState.PENDING, Instant.parse("2026-12-01T15:00:00Z"), null);
    }

    @SuppressWarnings("unchecked")
    private ExecutionService service() {
        ObjectProvider<ExecutionGateway> gateway = mock(ObjectProvider.class);
        return new ExecutionService(store, mock(PaperWallet.class), gateway,
                new ExecutionProperties(ExecutionMode.MANUAL, Duration.ofMinutes(30), Duration.ofSeconds(60), 15000),
                mock(ExitGuard.class), mock(PositionGuardStore.class),
                new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15))),
                mock(ContextAssembler.class), TransactionOperations.withoutTransaction());
    }

    private SignalBotTelegramBot bot() throws Exception {
        SignalBotTelegramBot bot = spy(new SignalBotTelegramBot("token", "bot", mock(AccountQueryService.class),
                mock(PaperStateFormatter.class), sender, mock(DailyPnlStore.class), service(),
                new PortfolioProperties(PortfolioSource.PAPER, null)));
        doReturn(true).when(bot).execute(any(AnswerCallbackQuery.class));
        return bot;
    }

    private static void pressExecuted(SignalBotTelegramBot bot) {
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
}
