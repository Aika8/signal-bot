package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.application.account.AccountSnapshot;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.execution.ExecutionResult;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261216-4: a bot built with the public constructor answers and acts only for the configured chat; any other
 * chat, or every chat when none is configured, is silently ignored. Production wiring uses that constructor.
 */
class SignalBotAllowedChatTest {

    private static final String ALLOWED = "42";
    private static final long FOREIGN = 999L;

    private final AccountQueryService accountQuery = mock(AccountQueryService.class);
    private final PaperStateFormatter formatter = mock(PaperStateFormatter.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final ExecutionService executionService = mock(ExecutionService.class);
    private final JournalCommand journal = mock(JournalCommand.class);

    private SignalBotTelegramBot bot(String allowedChatId) {
        SignalBotTelegramBot bot = spy(new SignalBotTelegramBot("token", "bot", accountQuery, formatter, sender,
                dailyPnl, executionService, new PortfolioProperties(PortfolioSource.PAPER, null), journal,
                allowedChatId));
        // No live Telegram call on any path: answering the button press is stubbed.
        try {
            doReturn(true).when(bot).execute(any(AnswerCallbackQuery.class));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        return bot;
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
    void commandsFromAForeignChatSendNothing() {
        SignalBotTelegramBot bot = bot(ALLOWED);

        bot.onUpdateReceived(textUpdate(FOREIGN, "/portfolio"));
        bot.onUpdateReceived(textUpdate(FOREIGN, "/pnl"));
        bot.onUpdateReceived(textUpdate(FOREIGN, "/journal"));

        verifyNoInteractions(accountQuery, sender, dailyPnl, formatter, journal);
    }

    @Test
    void executionButtonsFromAForeignChatNeverReachTheExecutionService() throws Exception {
        SignalBotTelegramBot bot = bot(ALLOWED);

        bot.onUpdateReceived(callbackUpdate(FOREIGN, "exec:FILL:7"));
        bot.onUpdateReceived(callbackUpdate(FOREIGN, "exec:SKIP:7"));

        verifyNoInteractions(executionService, sender);
        verify(bot, never()).execute(any(AnswerCallbackQuery.class));
    }

    @Test
    void executionButtonsFromTheAllowedChatReachTheExecutionService() throws Exception {
        when(executionService.state(7L)).thenReturn(Optional.of(ExecutionState.PENDING));
        when(executionService.skip(7L, "skipped via Telegram")).thenReturn(
                new ExecutionResult(7L, ExecutionResult.Outcome.SKIPPED, ExecutionState.SKIPPED, null, null));
        SignalBotTelegramBot bot = bot(ALLOWED);

        bot.onUpdateReceived(callbackUpdate(42L, "exec:FILL:7"));
        bot.onUpdateReceived(callbackUpdate(42L, "exec:SKIP:7"));

        verify(executionService).state(7L);
        verify(executionService).skip(7L, "skipped via Telegram");
        verify(sender).send(eq(bot), eq(ALLOWED), eq("Reply with the fill price, or 'ok' for last price."));
        verify(sender).send(eq(bot), eq(ALLOWED), eq("Skipped."));
    }

    @Test
    void blankOrNullAllowedChatIgnoresEveryUpdate() {
        for (String blank : new String[] {"", "  ", null}) {
            SignalBotTelegramBot bot = bot(blank);

            bot.onUpdateReceived(textUpdate(42L, "/portfolio"));
            bot.onUpdateReceived(textUpdate(42L, "/pnl"));
            bot.onUpdateReceived(textUpdate(42L, "/journal"));
            bot.onUpdateReceived(callbackUpdate(42L, "exec:FILL:7"));
            bot.onUpdateReceived(callbackUpdate(42L, "exec:SKIP:7"));
        }

        verifyNoInteractions(accountQuery, sender, dailyPnl, formatter, executionService, journal);
    }

    @Test
    void telegramConfigBuildsTheBotWithTheConfiguredChatId() throws Exception {
        Path config = Path.of("src/main/java/io/github/signalbot/telegram/TelegramConfig.java");
        assertThat(config).exists();
        String source = Files.readString(config);

        Matcher call = Pattern.compile("new SignalBotTelegramBot\\(([^;]*)\\);").matcher(source);
        assertThat(call.find()).as("TelegramConfig calls new SignalBotTelegramBot(...)").isTrue();
        assertThat(call.group(1)).contains("props.chatId()");
        assertThat(call.find()).as("only one construction in TelegramConfig").isFalse();
    }

    @Test
    void theUnguardedConstructorsAreNotPublic() {
        List<Constructor<?>> constructors = Arrays.asList(SignalBotTelegramBot.class.getDeclaredConstructors());

        assertThat(constructors).filteredOn(c -> c.getParameterCount() == 8 || c.getParameterCount() == 9)
                .hasSize(2)
                .allSatisfy(c -> assertThat(Modifier.isPublic(c.getModifiers())).isFalse());
        assertThat(constructors).filteredOn(c -> Modifier.isPublic(c.getModifiers()))
                .singleElement()
                .satisfies(c -> assertThat(c.getParameterCount()).isEqualTo(10));
    }
}
