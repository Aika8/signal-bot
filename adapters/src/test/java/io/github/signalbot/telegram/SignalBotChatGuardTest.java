package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.application.account.AccountSnapshot;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** AUTO-20261207-1: the bot answers and acts only for the configured chat; any other chat is silently ignored. */
class SignalBotChatGuardTest {

    private static final String ALLOWED = "42";
    private static final long FOREIGN = 999L;

    private final AccountQueryService accountQuery = mock(AccountQueryService.class);
    private final PaperStateFormatter formatter = mock(PaperStateFormatter.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final ExecutionService executionService = mock(ExecutionService.class);

    private SignalBotTelegramBot bot(String allowedChatId) {
        return new SignalBotTelegramBot("token", "bot", accountQuery, formatter, sender, dailyPnl, executionService,
                new PortfolioProperties(PortfolioSource.PAPER, null), allowedChatId);
    }

    private static Message message(long chatId, String text) {
        Chat chat = new Chat();
        chat.setId(chatId);
        Message message = new Message();
        message.setChat(chat);
        message.setText(text);
        return message;
    }

    private static Update textUpdate(long chatId, String text) {
        Update update = new Update();
        update.setMessage(message(chatId, text));
        return update;
    }

    private static Update callbackUpdate(long chatId, String data) {
        CallbackQuery query = new CallbackQuery();
        query.setId("cb-1");
        query.setData(data);
        query.setMessage(message(chatId, "Execute?"));
        Update update = new Update();
        update.setCallbackQuery(query);
        return update;
    }

    @Test
    void portfolioFromTheAllowedChatIsAnswered() throws Exception {
        AccountSnapshot snapshot = new AccountSnapshot(null, List.of());
        when(accountQuery.snapshot()).thenReturn(snapshot);
        when(formatter.format(snapshot)).thenReturn("holdings");
        SignalBotTelegramBot bot = bot(ALLOWED);

        bot.onUpdateReceived(textUpdate(42L, "/portfolio"));

        verify(accountQuery).snapshot();
        verify(sender).send(eq(bot), eq(ALLOWED), eq("Source: PAPER\nholdings"));
    }

    @Test
    void portfolioAndPnlFromAForeignChatSendNothing() {
        SignalBotTelegramBot bot = bot(ALLOWED);

        bot.onUpdateReceived(textUpdate(FOREIGN, "/portfolio"));
        bot.onUpdateReceived(textUpdate(FOREIGN, "/pnl"));

        verifyNoInteractions(accountQuery, sender, dailyPnl, formatter);
    }

    @Test
    void executionButtonsFromAForeignChatNeverReachTheExecutionService() {
        SignalBotTelegramBot bot = bot(ALLOWED);

        bot.onUpdateReceived(callbackUpdate(FOREIGN, "exec:FILL:7"));
        bot.onUpdateReceived(callbackUpdate(FOREIGN, "exec:SKIP:7"));

        verifyNoInteractions(executionService, sender);
    }

    @Test
    void blankAllowedChatIgnoresEveryUpdate() {
        for (String blank : new String[] {"", "  ", null}) {
            SignalBotTelegramBot bot = bot(blank);

            bot.onUpdateReceived(textUpdate(42L, "/portfolio"));
            bot.onUpdateReceived(textUpdate(42L, "/pnl"));
            bot.onUpdateReceived(callbackUpdate(42L, "exec:FILL:7"));
            bot.onUpdateReceived(callbackUpdate(42L, "exec:SKIP:7"));
        }

        verifyNoInteractions(accountQuery, sender, dailyPnl, formatter, executionService);
    }
}
