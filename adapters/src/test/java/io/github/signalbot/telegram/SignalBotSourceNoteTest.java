package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO-20261211-10: under a file or private source, /pnl and /portfolio say which numbers come from where. */
class SignalBotSourceNoteTest {

    private static final long CHAT = 42L;
    private static final String CHAT_ID = "42";

    private final AccountQueryService accountQuery = mock(AccountQueryService.class);
    private final PaperStateFormatter formatter = mock(PaperStateFormatter.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final ExecutionService executionService = mock(ExecutionService.class);

    private SignalBotTelegramBot bot(PortfolioSource source) throws Exception {
        SignalBotTelegramBot bot = spy(new SignalBotTelegramBot("token", "bot", accountQuery, formatter, sender,
                dailyPnl, executionService, new PortfolioProperties(source, null)));
        // No live Telegram call.
        doReturn(true).when(bot).execute(any(AnswerCallbackQuery.class));
        when(formatter.format(any())).thenReturn("PORTFOLIO TEXT");
        when(formatter.formatPnl(any(), any())).thenReturn("PNL TEXT");
        when(dailyPnl.realizedOn(any())).thenReturn(BigDecimal.ZERO);
        return bot;
    }

    @ParameterizedTest
    @EnumSource(value = PortfolioSource.class, names = {"FILE", "PRIVATE"})
    void pnlNamesTheSourceAndThePaperWalletRealized(PortfolioSource source) throws Exception {
        SignalBotTelegramBot bot = bot(source);

        text(bot, "/pnl");

        verify(sender).send(bot, CHAT_ID, "Source: " + source + "\nPNL TEXT\n"
                + "Realized today counts paper-wallet fills only; Total and Open positions come from source "
                + source + ".");
    }

    @ParameterizedTest
    @EnumSource(value = PortfolioSource.class, names = {"FILE", "PRIVATE"})
    void portfolioSaysConfirmedTradesAreBookedInThePaperWallet(PortfolioSource source) throws Exception {
        SignalBotTelegramBot bot = bot(source);

        text(bot, "/portfolio");

        verify(sender).send(bot, CHAT_ID, "Source: " + source + "\nPORTFOLIO TEXT\n"
                + "Trades confirmed with Executed are booked in the paper wallet and are not shown here.");
    }

    @ParameterizedTest
    @EnumSource(value = PortfolioSource.class, names = {"PAPER"})
    void paperOutputIsUnchanged(PortfolioSource source) throws Exception {
        SignalBotTelegramBot bot = bot(source);

        text(bot, "/pnl");
        text(bot, "/portfolio");

        verify(sender).send(bot, CHAT_ID, "PNL TEXT");
        verify(sender).send(bot, CHAT_ID, "Source: PAPER\nPORTFOLIO TEXT");
    }

    private static void text(SignalBotTelegramBot bot, String text) {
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
