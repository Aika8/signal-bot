package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.scan.ScanLauncher;
import io.github.signalbot.scan.ScanTrigger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** D-017: {@code /scan} starts the market scan for the allowed chat only, answers at once, sends the result later. */
class SignalBotScanCommandTest {

    private final TelegramSender sender = mock(TelegramSender.class);
    private final ScanLauncher launcher = mock(ScanLauncher.class);

    private SignalBotTelegramBot bot(ScanLauncher scanLauncher) {
        SignalBotTelegramBot bot = new SignalBotTelegramBot("token", "bot", mock(AccountQueryService.class),
                mock(PaperStateFormatter.class), sender, mock(DailyPnlStore.class), mock(ExecutionService.class),
                new PortfolioProperties(PortfolioSource.PAPER, null), mock(JournalCommand.class), "42");
        bot.enableScan(new ScanCommand(scanLauncher));
        return bot;
    }

    private static Update scan(long chatId) {
        Chat chat = new Chat();
        chat.setId(chatId);
        Message message = new Message();
        message.setChat(chat);
        message.setText("/scan");
        Update update = new Update();
        update.setMessage(message);
        return update;
    }

    @Test
    void aForeignChatStartsNothingAndGetsNoAnswer() {
        bot(launcher).onUpdateReceived(scan(999));

        verifyNoInteractions(launcher, sender);
    }

    @Test
    void theAllowedChatGetsAnAnswerAtOnceAndTheResultLaterInParts() throws Exception {
        when(launcher.start(eq(ScanTrigger.MANUAL), any(), any())).thenReturn(true);
        SignalBotTelegramBot bot = bot(launcher);

        bot.onUpdateReceived(scan(42));

        verify(sender).send(bot, "42", ScanCommand.STARTED);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<String>> result = ArgumentCaptor.forClass(Consumer.class);
        verify(launcher).start(any(), any(), result.capture());
        result.getValue().accept("x".repeat(TelegramText.MAX_LENGTH + 1));
        verify(sender, times(3)).send(eq(bot), eq("42"), any());
    }

    @Test
    void aRunningScanAndASwitchedOffScanSaySo() throws Exception {
        when(launcher.start(any(), any(), any())).thenReturn(false);
        SignalBotTelegramBot busy = bot(launcher);
        SignalBotTelegramBot off = bot(null);

        busy.onUpdateReceived(scan(42));
        off.onUpdateReceived(scan(42));

        verify(sender).send(busy, "42", ScanCommand.BUSY);
        verify(sender).send(off, "42", ScanCommand.OFF);
        assertThat(ScanCommand.OFF).contains("SCAN_ENABLED=false");
    }
}
