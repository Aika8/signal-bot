package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.application.review.JournalEntry;
import io.github.signalbot.application.review.JournalFormatter;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.JournalStore;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SB-603: {@code /journal} shows the last 10 trades, newest first; a store failure is a warning line. */
class JournalCommandTest {

    /** A fake store: no database, the rows come from the supplier. */
    private static final class FakeJournalStore extends JournalStore {
        private final Supplier<List<JournalEntry>> rows;

        FakeJournalStore(Supplier<List<JournalEntry>> rows) {
            super(null, null);
            this.rows = rows;
        }

        @Override
        public List<JournalEntry> entries() {
            return rows.get();
        }
    }

    private static JournalEntry open(int day, String symbol) {
        return new JournalEntry(LocalDate.of(2026, 11, day), symbol, new BigDecimal("100.00"),
                new BigDecimal("95.00"), "atr", "reason " + symbol, null, null, null, null);
    }

    private static List<JournalEntry> trades(int count) {
        List<JournalEntry> list = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            list.add(open(i, "S" + i));
        }
        return list;
    }

    @Test
    void showsTheLastTenEntriesNewestFirst() {
        List<JournalEntry> all = trades(12);

        String reply = new JournalCommand(new FakeJournalStore(() -> all)).reply();

        List<JournalEntry> expected = new ArrayList<>();
        for (int i = 11; i >= 2; i--) {
            expected.add(all.get(i));
        }
        assertThat(reply).isEqualTo(JournalFormatter.format(expected));
        assertThat(reply).startsWith("2026-11-12 S12 ").contains("2026-11-03 S3 ").doesNotContain("S2 ")
                .doesNotContain("S1 ");
    }

    @Test
    void fewerThanTenShowsAllNewestFirst() {
        String reply = new JournalCommand(new FakeJournalStore(() -> trades(2))).reply();

        assertThat(reply).isEqualTo(JournalFormatter.format(List.of(open(2, "S2"), open(1, "S1"))));
    }

    @Test
    void emptyJournalSaysSo() {
        assertThat(new JournalCommand(new FakeJournalStore(List::of)).reply())
                .isEqualTo(JournalFormatter.format(List.of()));
    }

    @Test
    void databaseFailureIsAnInternalErrorLineNotAnException() {
        JournalCommand command = new JournalCommand(new FakeJournalStore(() -> {
            throw new DataAccessResourceFailureException("db down at jdbc:postgresql://secret");
        }));

        assertThat(command.reply())
                .isEqualTo("⚠️ /journal unavailable: internal error (DataAccessResourceFailureException); see the log");
    }

    @Test
    void sourceFailureShowsItsMessage() {
        JournalCommand command = new JournalCommand(new FakeJournalStore(() -> {
            throw new SourceFailureException("db", "journal timed out");
        }));

        assertThat(command.reply()).startsWith("⚠️ /journal unavailable: ").contains("journal timed out");
    }

    @Test
    void botAnswersJournalWithTheCommandReply() throws Exception {
        TelegramSender sender = mock(TelegramSender.class);
        JournalCommand journal = new JournalCommand(new FakeJournalStore(() -> trades(1)));
        SignalBotTelegramBot bot = new SignalBotTelegramBot("token", "bot", mock(AccountQueryService.class),
                mock(PaperStateFormatter.class), sender, mock(DailyPnlStore.class), mock(ExecutionService.class),
                new PortfolioProperties(PortfolioSource.PAPER, null), journal);

        Message message = mock(Message.class);
        when(message.hasText()).thenReturn(true);
        when(message.getText()).thenReturn("/journal");
        when(message.getChatId()).thenReturn(42L);
        Update update = mock(Update.class);
        when(update.hasCallbackQuery()).thenReturn(false);
        when(update.hasMessage()).thenReturn(true);
        when(update.getMessage()).thenReturn(message);
        bot.onUpdateReceived(update);

        verify(sender).send(bot, "42", journal.reply());
    }
}
