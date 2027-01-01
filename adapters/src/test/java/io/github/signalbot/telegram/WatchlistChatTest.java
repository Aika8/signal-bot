package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.application.scan.Sector;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.PickStore.Proposal;
import io.github.signalbot.persistence.PickStore.State;
import io.github.signalbot.scan.WatchlistDecisions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** D-018: proposed stocks in Telegram, their buttons and {@code /watchlist}. */
class WatchlistChatTest {

    private final TelegramSender sender = mock(TelegramSender.class);
    private final WatchlistDecisions decisions = mock(WatchlistDecisions.class);
    private final SignalBotTelegramBot bot = bot();
    private final WatchlistChat chat = new WatchlistChat(new OperatorChat(provider(bot), sender,
            new TelegramProperties(true, "token", "bot", "42")), decisions);

    private SignalBotTelegramBot bot() {
        SignalBotTelegramBot spied = spy(new SignalBotTelegramBot("token", "bot", mock(AccountQueryService.class),
                mock(PaperStateFormatter.class), sender, mock(DailyPnlStore.class), mock(ExecutionService.class),
                new PortfolioProperties(PortfolioSource.PAPER, null), mock(JournalCommand.class), "42"));
        try {
            doReturn(true).when(spied).execute(any(AnswerCallbackQuery.class));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return spied;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private static Proposal proposal(long id, String symbol, String replaces) {
        return new Proposal(id, 7, symbol, symbol + " Inc", Sector.values()[0].name(), "sells things", "competition",
                replaces, State.PENDING);
    }

    private static Message message(long chatId, String text) {
        Chat chat = new Chat();
        chat.setId(chatId);
        Message message = new Message();
        message.setChat(chat);
        message.setText(text);
        return message;
    }

    private static Update press(long chatId, String data) {
        CallbackQuery query = new CallbackQuery();
        query.setId("1");
        query.setData(data);
        query.setMessage(message(chatId, "x"));
        Update update = new Update();
        update.setCallbackQuery(query);
        return update;
    }

    private List<InlineKeyboardButton> buttons() throws Exception {
        ArgumentCaptor<InlineKeyboardMarkup> markup = ArgumentCaptor.forClass(InlineKeyboardMarkup.class);
        verify(sender).sendMarkup(eq(bot), eq("42"), any(), markup.capture());
        return markup.getValue().getKeyboard().stream().flatMap(List::stream).toList();
    }

    @Test
    void theFirstListIsOneMessageWithADeclineButtonPerStockAndOneApproval() throws Exception {
        chat.ask(List.of(proposal(1, "KO", null), proposal(2, "JPM", null)), true);

        assertThat(buttons()).extracting(InlineKeyboardButton::getText)
                .containsExactly("Decline KO", "Decline JPM", "Approve the rest");
        assertThat(buttons()).extracting(InlineKeyboardButton::getCallbackData)
                .containsExactly("pick:NO:1", "pick:NO:2", "pick:LIST:7");
        assertThat(WatchlistChat.listText(List.of(proposal(1, "KO", null))))
                .contains("KO — KO Inc").contains("Why: sells things").contains("Risk: competition");
    }

    @Test
    void aWeeklyChangeSaysWhatLeavesAndWhatComes() throws Exception {
        chat.ask(List.of(proposal(3, "KO", "PEP")), false);

        assertThat(buttons()).extracting(InlineKeyboardButton::getCallbackData).containsExactly("pick:OK:3", "pick:NO:3");
        assertThat(WatchlistChat.changeText(proposal(3, "KO", "PEP"))).startsWith("Proposed change: PEP out, KO in");
        assertThat(WatchlistChat.changeText(proposal(3, "KO", null))).startsWith("Proposed change: add KO");
    }

    @Test
    void eachButtonReachesItsDecisionAndTheReplyIsSent() throws Exception {
        bot.enableWatchlist(chat);
        when(decisions.approveList(7)).thenReturn("list ok");
        when(decisions.approveChange(3)).thenReturn("change ok");
        when(decisions.decline(1)).thenReturn("declined");

        bot.onUpdateReceived(press(42, "pick:LIST:7"));
        bot.onUpdateReceived(press(42, "pick:OK:3"));
        bot.onUpdateReceived(press(42, "pick:NO:1"));

        verify(sender).send(bot, "42", "list ok");
        verify(sender).send(bot, "42", "change ok");
        verify(sender).send(bot, "42", "declined");
    }

    @Test
    void aForeignChatDecidesNothing() {
        bot.enableWatchlist(chat);

        bot.onUpdateReceived(press(999, "pick:LIST:7"));

        verifyNoInteractions(decisions, sender);
    }

    @Test
    void theCommandShowsTheListAndAsksAgainAboutWhatWaits() throws Exception {
        bot.enableWatchlist(chat);
        when(decisions.pending()).thenReturn(List.of(proposal(3, "KO", "PEP")));
        when(decisions.status()).thenReturn("Watching 10: ...");
        Update update = new Update();
        update.setMessage(message(42, "/watchlist"));

        bot.onUpdateReceived(update);

        assertThat(buttons()).hasSize(2);
        verify(sender).send(bot, "42", "Watching 10: ...");
    }
}
