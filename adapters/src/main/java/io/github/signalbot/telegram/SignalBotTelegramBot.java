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
import java.util.function.Supplier;

/**
 * Long-polling Telegram bot: {@code /portfolio}, {@code /pnl}, {@code /journal}, {@code /scan},
 * {@code /watchlist}, {@code /result}, and the
 * execution confirmation flow (Executed/Skipped buttons, then a fill-price reply).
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
    /** Null until {@link #enableScan}: {@code /scan} is then ignored like any unknown text. */
    private volatile ScanCommand scan;
    /** Null until {@link #enableWatchlist}: {@code /watchlist} is then ignored like any unknown text. */
    private volatile WatchlistChat watchlist;
    /** Null until {@link #enableResult}: {@code /result} is then ignored like any unknown text. */
    private volatile Supplier<String> result;
    /** The only chat the bot acts for ({@code signalbot.telegram.chat-id}); blank means none. Used only when guarded. */
    private final String allowedChatId;
    /** False only for the package-private test constructors (the private "unguarded" marker). */
    private final boolean guarded;
    private static final boolean GUARDED = true;
    private static final boolean UNGUARDED = false;
    /** chatId -> execution id awaiting a fill-price reply. */
    private final Map<String, Long> awaitingPrice = new ConcurrentHashMap<>();

    /** Tests only: no chat guard. Every chat is served, as before AUTO-20261216-4. */
    SignalBotTelegramBot(String token, String username, AccountQueryService accountQuery,
                         PaperStateFormatter formatter, TelegramSender sender, DailyPnlStore dailyPnl,
                         ExecutionService executionService, PortfolioProperties portfolio) {
        this(token, username, accountQuery, formatter, sender, dailyPnl, executionService, portfolio, null);
    }

    /** Tests only: no chat guard. Every chat is served, as before AUTO-20261216-4. */
    SignalBotTelegramBot(String token, String username, AccountQueryService accountQuery,
                         PaperStateFormatter formatter, TelegramSender sender, DailyPnlStore dailyPnl,
                         ExecutionService executionService, PortfolioProperties portfolio,
                         JournalCommand journal) {
        this(token, username, accountQuery, formatter, sender, dailyPnl, executionService, portfolio, journal,
                null, UNGUARDED);
    }

    /**
     * The production constructor: the bot acts only for {@code allowedChatId} ({@code signalbot.telegram.chat-id});
     * any other chat is silently ignored, and a blank or null {@code allowedChatId} serves nobody.
     */
    public SignalBotTelegramBot(String token, String username, AccountQueryService accountQuery,
                                PaperStateFormatter formatter, TelegramSender sender, DailyPnlStore dailyPnl,
                                ExecutionService executionService, PortfolioProperties portfolio,
                                JournalCommand journal, String allowedChatId) {
        this(token, username, accountQuery, formatter, sender, dailyPnl, executionService, portfolio, journal,
                allowedChatId, GUARDED);
    }

    private SignalBotTelegramBot(String token, String username, AccountQueryService accountQuery,
                                 PaperStateFormatter formatter, TelegramSender sender, DailyPnlStore dailyPnl,
                                 ExecutionService executionService, PortfolioProperties portfolio,
                                 JournalCommand journal, String allowedChatId, boolean guarded) {
        super(token);
        this.username = username;
        this.accountQuery = accountQuery;
        this.formatter = formatter;
        this.sender = sender;
        this.dailyPnl = dailyPnl;
        this.executionService = executionService;
        this.portfolio = portfolio;
        this.journal = journal;
        this.allowedChatId = allowedChatId;
        this.guarded = guarded;
    }

    /** Gives the bot the {@code /scan} command; called once, before the bot is registered. */
    public void enableScan(ScanCommand scanCommand) {
        this.scan = scanCommand;
    }

    /** Gives the bot {@code /watchlist} and the buttons of proposed stocks; called once, before it is registered. */
    public void enableWatchlist(WatchlistChat watchlistChat) {
        this.watchlist = watchlistChat;
    }

    /** Gives the bot {@code /result}, the result next to SPY; called once, before the bot is registered. */
    public void enableResult(Supplier<String> resultSection) {
        this.result = resultSection;
    }

    @Override
    public String getBotUsername() {
        return username;
    }

    @Override
    public void onUpdateReceived(Update update) {
        try {
            if (guarded && !fromAllowedChat(update)) {
                return;
            }
            if (update.hasCallbackQuery()) {
                handleCallback(update.getCallbackQuery());
            } else if (update.hasMessage() && update.getMessage().hasText()) {
                handleText(update.getMessage().getChatId().toString(), update.getMessage().getText().trim());
            }
        } catch (Exception e) {
            LOG.warn("Failed to handle Telegram update: {}", e.getMessage());
        }
    }

    /**
     * AUTO-20261216-4 (spec of AUTO-20261207-1): only the configured chat is served. A foreign chat gets no reply at
     * all (a reply would confirm the bot exists); a blank configured chat id serves nobody. The chat id comes from
     * the message, or for a button from the callback's message.
     */
    private boolean fromAllowedChat(Update update) {
        Long chatId = null;
        if (update.hasCallbackQuery()) {
            CallbackQuery query = update.getCallbackQuery();
            if (query.getMessage() != null) {
                chatId = query.getMessage().getChatId();
            }
        } else if (update.hasMessage()) {
            chatId = update.getMessage().getChatId();
        }
        if (allowedChatId == null || allowedChatId.isBlank() || chatId == null
                || !allowedChatId.trim().equals(chatId.toString())) {
            LOG.warn("Ignoring Telegram update from chat {} (not the configured chat).", chatId);
            return false;
        }
        return true;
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
                case ScanCommand.COMMAND -> {
                    if (scan != null) {
                        sender.send(this, chatId, scan.start(later -> sendLater(chatId, later)));
                    }
                }
                case WatchlistChat.COMMAND -> {
                    if (watchlist != null) {
                        sender.send(this, chatId, watchlist.status());
                    }
                }
                case "/result" -> {
                    if (result != null) {
                        sender.send(this, chatId, result.get());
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

    /** A message from another thread (the scan's), split to Telegram's size; a failed part is logged and ends it. */
    private void sendLater(String chatId, String text) {
        try {
            for (String part : TelegramText.split(text)) {
                sender.send(this, chatId, part);
            }
        } catch (Exception e) {
            LOG.warn("Failed to send a scan message: {}", e.getMessage());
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
                sender.send(this, chatId, result.operatorMessage());
                return;
            }
            BigDecimal price;
            try {
                price = new BigDecimal(withDecimalPoint(text));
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
            sender.send(this, chatId, result.operatorMessage());
        } catch (RuntimeException e) {
            replyInternalError(chatId, "fill", e);
        }
    }

    /**
     * AUTO-20261201-18: a decimal comma ({@code 182,40}, as a ru-locale keyboard offers it) is read as a decimal point,
     * but only when the text has exactly one comma and no point; anything else is parsed as typed, so there are no
     * thousands separators ({@code 1,234.5} and {@code 1.234,5} stay invalid).
     */
    private static String withDecimalPoint(String text) {
        boolean oneComma = text.indexOf(',') >= 0 && text.indexOf(',') == text.lastIndexOf(',');
        return oneComma && text.indexOf('.') < 0 ? text.replace(',', '.') : text;
    }

    private void handleCallback(CallbackQuery query) throws Exception {
        String chatId = query.getMessage().getChatId().toString();
        String data = query.getData();
        execute(AnswerCallbackQuery.builder().callbackQueryId(query.getId()).build());
        if (data.startsWith(WatchlistChat.CALLBACK)) {
            try {
                if (watchlist != null) {
                    sender.send(this, chatId, watchlist.answer(data));
                }
            } catch (RuntimeException e) {
                replyInternalError(chatId, "watchlist", e);
            }
            return;
        }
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
