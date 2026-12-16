package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountQueryService;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionResult;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Long-polling Telegram bot: {@code /portfolio}, {@code /pnl}, {@code /journal}, and the execution
 * confirmation flow (Executed/Skipped buttons, then a fill-price reply).
 */
public class SignalBotTelegramBot extends TelegramLongPollingBot {

    private static final Logger LOG = LoggerFactory.getLogger(SignalBotTelegramBot.class);
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    private final String username;
    private final AccountQueryService accountQuery;
    private final PaperStateFormatter formatter;
    private final TelegramSender sender;
    private final DailyPnlStore dailyPnl;
    private final ExecutionService executionService;
    private final PortfolioProperties portfolio;
    /** Null when built without a journal: {@code /journal} is then ignored like any unknown text. */
    private final JournalCommand journal;
    /** chatId -> execution id awaiting a fill-price reply. */
    private final Map<String, Long> awaitingPrice = new ConcurrentHashMap<>();

    public SignalBotTelegramBot(String token, String username, AccountQueryService accountQuery,
                                PaperStateFormatter formatter, TelegramSender sender, DailyPnlStore dailyPnl,
                                ExecutionService executionService, PortfolioProperties portfolio) {
        this(token, username, accountQuery, formatter, sender, dailyPnl, executionService, portfolio, null);
    }

    public SignalBotTelegramBot(String token, String username, AccountQueryService accountQuery,
                                PaperStateFormatter formatter, TelegramSender sender, DailyPnlStore dailyPnl,
                                ExecutionService executionService, PortfolioProperties portfolio,
                                JournalCommand journal) {
        super(token);
        this.username = username;
        this.accountQuery = accountQuery;
        this.formatter = formatter;
        this.sender = sender;
        this.dailyPnl = dailyPnl;
        this.executionService = executionService;
        this.portfolio = portfolio;
        this.journal = journal;
    }

    @Override
    public String getBotUsername() {
        return username;
    }

    @Override
    public void onUpdateReceived(Update update) {
        try {
            if (update.hasCallbackQuery()) {
                handleCallback(update.getCallbackQuery());
            } else if (update.hasMessage() && update.getMessage().hasText()) {
                handleText(update.getMessage().getChatId().toString(), update.getMessage().getText().trim());
            }
        } catch (Exception e) {
            LOG.warn("Failed to handle Telegram update: {}", e.getMessage());
        }
    }

    private void handleText(String chatId, String text) throws Exception {
        Long awaitingId = awaitingPrice.get(chatId);
        // A command never answers the fill-price question: it runs as usual and the execution keeps waiting.
        if (awaitingId != null && !text.startsWith("/")) {
            resolveFillPrice(chatId, awaitingId, text);
            return;
        }
        try {
            switch (text) {
                case "/portfolio" -> sender.send(this, chatId,
                        "Source: " + portfolio.source() + "\n" + formatter.format(accountQuery.snapshot())
                                + portfolioSourceNote());
                case "/pnl" -> sender.send(this, chatId, pnlSourcePrefix()
                        + formatter.formatPnl(accountQuery.snapshot(), dailyPnl.realizedOn(LocalDate.now(ALMATY)))
                        + pnlSourceNote());
                case "/journal" -> {
                    if (journal != null) {
                        sender.send(this, chatId, journal.reply());
                    }
                }
                default -> { /* ignore */ }
            }
        } catch (SourceFailureException e) {
            LOG.error("{} failed: {}", text, e.getMessage(), e);
            sender.send(this, chatId, "\u26a0\ufe0f " + text + " unavailable: " + e.getMessage());
        } catch (RuntimeException e) {
            // AUTO-20261207-3: any other failure gets a reply too; only the class name, the message may carry SQL or a URL.
            LOG.error("{} failed with an internal error", text, e);
            sender.send(this, chatId, "\u26a0\ufe0f " + text + " unavailable: internal error ("
                    + e.getClass().getSimpleName() + "); see the log");
        }
    }

    // AUTO-20261211-10: under a file or private source, say which numbers come from where; PAPER output is unchanged.
    private boolean nonPaperSource() {
        return portfolio.source() != PortfolioSource.PAPER;
    }

    private String pnlSourcePrefix() {
        return nonPaperSource() ? "Source: " + portfolio.source() + "\n" : "";
    }

    private String pnlSourceNote() {
        return nonPaperSource()
                ? "\nRealized today counts paper-wallet fills only; Total and Open positions come from source "
                        + portfolio.source() + "."
                : "";
    }

    private String portfolioSourceNote() {
        return nonPaperSource()
                ? "\nTrades confirmed with Executed are booked in the paper wallet and are not shown here."
                : "";
    }

    private void resolveFillPrice(String chatId, long executionId, String text) throws Exception {
        try {
            if (text.equalsIgnoreCase("ok")) {
                ExecutionResult result = executionService.fillAtLastPrice(executionId);
                if (result.outcome() != ExecutionResult.Outcome.NO_PRICE) {
                    awaitingPrice.remove(chatId, executionId);
                }
                sender.send(this, chatId, result.message());
                return;
            }
            BigDecimal price;
            try {
                price = new BigDecimal(text);
            } catch (NumberFormatException e) {
                sender.send(this, chatId, "Invalid price. Reply with a number, or 'ok' for last price.");
                return;
            }
            if (price.signum() <= 0) {
                sender.send(this, chatId, "Price must be positive. Reply with a number, or 'ok' for last price.");
                return;
            }
            ExecutionResult result = executionService.fill(executionId, price);
            // AUTO-20261210-19: the question is dropped only once the fill returned, so a failed fill can be retried.
            awaitingPrice.remove(chatId, executionId);
            sender.send(this, chatId, result.message());
        } catch (RuntimeException e) {
            replyInternalError(chatId, "fill", e);
        }
    }

    private void handleCallback(CallbackQuery query) throws Exception {
        String chatId = query.getMessage().getChatId().toString();
        String data = query.getData();
        execute(AnswerCallbackQuery.builder().callbackQueryId(query.getId()).build());
        String action = data.startsWith("exec:SKIP:") ? "skip" : "fill";
        try {
            long executionId = Long.parseLong(data.substring(data.lastIndexOf(':') + 1));
            if (data.startsWith("exec:FILL:")) {
                ExecutionState state = executionService.state(executionId).orElse(null);
                if (state != ExecutionState.PENDING) {
                    sender.send(this, chatId, state == null ? "Execution " + executionId + " not found."
                            : "Execution " + executionId + " is already " + state + "; nothing changed.");
                    return;
                }
                awaitingPrice.put(chatId, executionId);
                sender.send(this, chatId, "Reply with the fill price, or 'ok' for last price.");
            } else if (data.startsWith("exec:SKIP:")) {
                awaitingPrice.remove(chatId, executionId);
                sender.send(this, chatId, executionService.skip(executionId, "skipped via Telegram").message());
            }
        } catch (RuntimeException e) {
            replyInternalError(chatId, action, e);
        }
    }

    /** Same treatment as AUTO-20261207-3: ERROR with the stack trace, reply with the class name only. */
    private void replyInternalError(String chatId, String action, RuntimeException e) throws Exception {
        LOG.error("{} failed with an internal error", action, e);
        sender.send(this, chatId, "\u26a0\ufe0f " + action + " unavailable: internal error ("
                + e.getClass().getSimpleName() + "); see the log");
    }
}
