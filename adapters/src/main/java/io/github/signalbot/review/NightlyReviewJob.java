package io.github.signalbot.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.application.review.Expectancy;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.decision.ClaudeSpend;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.execution.LatencyStats;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.DailyReviewStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.SlippageRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.result.ResultReport;
import io.github.signalbot.telegram.SignalBotTelegramBot;
import io.github.signalbot.telegram.TelegramSender;
import io.github.signalbot.telegram.TelegramText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Nightly job at 00:05 Almaty, the day that just ended: summarize that day (incl. latency, slippage, exec counts)
 * and the trades in R so far, review, store, push. Running after the day closes means no fill between the old 23:30
 * run and midnight falls between two reviews (AUTO-20261213-6). {@link #run()} still reviews today's Almaty date.
 * The "Trades in R" section is computed by code ({@link Expectancy}); Claude receives it inside
 * the summary, and the whole computed summary (portfolio total, realized P&L, counts, fees, today's trades and the
 * computed sections) is appended unchanged after Claude's written review, so the numbers never depend on Claude.
 * The "Held without a stop" line (SB-035) is computed and appended the same way: held positions with no stored guard,
 * e.g. after a Skipped or expired exit SELL, which disarms and deletes the guard.
 * AUTO-20261213-10: under a file or private portfolio source the summary starts with {@code Source: <SOURCE>} and the
 * held check is skipped, since stop guards are armed at paper fills only; PAPER output is unchanged.
 * AUTO-20261128-2: the portfolio is read once per review and that snapshot feeds both the total and the held check.
 */
@Component
public class NightlyReviewJob {

    private static final Logger LOG = LoggerFactory.getLogger(NightlyReviewJob.class);
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    private final PortfolioReader portfolioReader;
    private final DailyPnlStore dailyPnl;
    private final TradeQueryStore tradeQuery;
    private final ExecutionStore executionStore;
    private final DailyReviewStore reviewStore;
    private final ObjectProvider<ClaudeReviewer> reviewer;
    private final ObjectProvider<SignalBotTelegramBot> bot;
    private final TelegramSender sender;
    private final TelegramProperties telegram;
    private final ObjectMapper objectMapper;
    private final PositionGuardStore guardStore;
    private final PortfolioSource source;
    private final ClaudeSpend claudeSpend;
    /** The result next to SPY (D-019); {@code null} = not wired, no such section. */
    private final ResultReport resultReport;

    /** Without a guard store: the review says {@code Held without a stop: not checked}. */
    public NightlyReviewJob(PortfolioReader portfolioReader, DailyPnlStore dailyPnl, TradeQueryStore tradeQuery,
                            ExecutionStore executionStore, DailyReviewStore reviewStore,
                            ObjectProvider<ClaudeReviewer> reviewer, ObjectProvider<SignalBotTelegramBot> bot,
                            TelegramSender sender, TelegramProperties telegram, ObjectMapper objectMapper) {
        this(portfolioReader, dailyPnl, tradeQuery, executionStore, reviewStore, reviewer, bot, sender, telegram,
                objectMapper, null);
    }

    /** Without portfolio properties: behaves as {@code PAPER}. */
    public NightlyReviewJob(PortfolioReader portfolioReader, DailyPnlStore dailyPnl, TradeQueryStore tradeQuery,
                            ExecutionStore executionStore, DailyReviewStore reviewStore,
                            ObjectProvider<ClaudeReviewer> reviewer, ObjectProvider<SignalBotTelegramBot> bot,
                            TelegramSender sender, TelegramProperties telegram, ObjectMapper objectMapper,
                            PositionGuardStore guardStore) {
        this(portfolioReader, dailyPnl, tradeQuery, executionStore, reviewStore, reviewer, bot, sender, telegram,
                objectMapper, guardStore, null);
    }

    /** Without the Claude spend: the review has no "Claude calls" line. */
    public NightlyReviewJob(PortfolioReader portfolioReader, DailyPnlStore dailyPnl, TradeQueryStore tradeQuery,
                            ExecutionStore executionStore, DailyReviewStore reviewStore,
                            ObjectProvider<ClaudeReviewer> reviewer, ObjectProvider<SignalBotTelegramBot> bot,
                            TelegramSender sender, TelegramProperties telegram, ObjectMapper objectMapper,
                            PositionGuardStore guardStore, PortfolioProperties portfolio) {
        this(portfolioReader, dailyPnl, tradeQuery, executionStore, reviewStore, reviewer, bot, sender, telegram,
                objectMapper, guardStore, portfolio, null);
    }

    /** {@code portfolio} {@code null} (or a {@code null} source) means {@code PAPER}. */
    public NightlyReviewJob(PortfolioReader portfolioReader, DailyPnlStore dailyPnl, TradeQueryStore tradeQuery,
                            ExecutionStore executionStore, DailyReviewStore reviewStore,
                            ObjectProvider<ClaudeReviewer> reviewer, ObjectProvider<SignalBotTelegramBot> bot,
                            TelegramSender sender, TelegramProperties telegram, ObjectMapper objectMapper,
                            PositionGuardStore guardStore, PortfolioProperties portfolio, ClaudeSpend claudeSpend) {
        this(portfolioReader, dailyPnl, tradeQuery, executionStore, reviewStore, reviewer, bot, sender, telegram,
                objectMapper, guardStore, portfolio, claudeSpend, null);
    }

    @Autowired
    public NightlyReviewJob(PortfolioReader portfolioReader, DailyPnlStore dailyPnl, TradeQueryStore tradeQuery,
                            ExecutionStore executionStore, DailyReviewStore reviewStore,
                            ObjectProvider<ClaudeReviewer> reviewer, ObjectProvider<SignalBotTelegramBot> bot,
                            TelegramSender sender, TelegramProperties telegram, ObjectMapper objectMapper,
                            PositionGuardStore guardStore, PortfolioProperties portfolio, ClaudeSpend claudeSpend,
                            ResultReport resultReport) {
        this.portfolioReader = portfolioReader;
        this.dailyPnl = dailyPnl;
        this.tradeQuery = tradeQuery;
        this.executionStore = executionStore;
        this.reviewStore = reviewStore;
        this.reviewer = reviewer;
        this.bot = bot;
        this.sender = sender;
        this.telegram = telegram;
        this.objectMapper = objectMapper;
        this.guardStore = guardStore;
        this.source = portfolio == null || portfolio.source() == null ? PortfolioSource.PAPER : portfolio.source();
        this.claudeSpend = claudeSpend;
        this.resultReport = resultReport;
    }

    /** Reviews the Almaty day that has just ended (scheduled shortly after midnight Almaty). */
    @Scheduled(cron = "${signalbot.trigger.nightly-review-cron:0 5 0 * * *}", zone = "Asia/Almaty")
    public void runForPreviousDay() {
        review(LocalDate.now(ALMATY).minusDays(1));
    }

    /** Reviews today's Almaty date; not scheduled. */
    public void run() {
        review(LocalDate.now(ALMATY));
    }

    /** Summarizes, reviews, stores and pushes the Almaty day {@code today}: the window {@code [today 00:00, +1 day)}. */
    public void review(LocalDate today) {
        Instant dayStart = today.atStartOfDay(ALMATY).toInstant();
        Instant dayEnd = today.plusDays(1).atStartOfDay(ALMATY).toInstant();

        String computed;
        String summary;
        try {
            Portfolio portfolio = portfolioReader.read();
            computed = heldWithoutStop(portfolio) + claudeCalls(dayStart, dayEnd) + tradesInR()
                    + (resultReport == null ? "" : resultReport.section(portfolio));
            summary = buildSummary(today, dayStart, dayEnd, portfolio) + computed;
        } catch (RuntimeException e) {
            LOG.error("Nightly review for {} could not be built; nothing stored", today, e);
            send("Daily review " + today + " could not be built: " + reason(e) + ". Nothing stored; see the log.");
            return;
        }
        String review = summary;
        ClaudeReviewer r = reviewer.getIfAvailable();
        if (r != null) {
            try {
                review = r.review(summary) + "\n\n" + summary;
            } catch (Exception e) {
                LOG.warn("Nightly review call failed: {}; storing raw summary", e.getMessage());
            }
        }
        persist(today, review, summary);
        push(review);
    }

    private String buildSummary(LocalDate day, Instant dayStart, Instant dayEnd, Portfolio portfolio) {
        List<Long> latencies = executionStore.latenciesBetween(dayStart, dayEnd);
        List<SlippageRow> slippage = executionStore.slippageBetween(dayStart, dayEnd);
        StringBuilder sb = new StringBuilder();
        if (source != PortfolioSource.PAPER) {
            sb.append("Source: ").append(source).append('\n');
        }
        sb.append("Date: ").append(day).append('\n');
        sb.append("Portfolio total: ").append(portfolio.totalValueKzt()).append(" KZT\n");
        sb.append("Realized P&L today: ").append(dailyPnl.realizedOn(day)).append(" KZT\n");
        sb.append("Fills: ").append(latencies.size())
                .append(", EXPIRED: ").append(executionStore.countInStateBetween(ExecutionState.EXPIRED, dayStart, dayEnd))
                .append(", SKIPPED: ").append(executionStore.countInStateBetween(ExecutionState.SKIPPED, dayStart, dayEnd))
                .append('\n');
        sb.append("Latency median/max (ms): ").append(LatencyStats.median(latencies))
                .append(" / ").append(LatencyStats.max(latencies)).append('\n');
        sb.append("Avg slippage against you (BUY fill − ref, SELL ref − fill, price currency): ").append(avgSlippage(slippage)).append('\n');
        ExecutionStore.FeeTotals fees = executionStore.feeTotalsBetween(dayStart, dayEnd);
        sb.append("Fees KZT (per-share / per-order / percentage / total): ")
                .append(fees.perShare()).append(" / ").append(fees.perOrder())
                .append(" / ").append(fees.percentage()).append(" / ").append(fees.total()).append('\n');
        List<String> trades = tradeQuery.summariesBetween(dayStart, dayEnd);
        sb.append("Trades (").append(trades.size()).append("):\n");
        trades.forEach(t -> sb.append("  - ").append(t).append('\n'));
        return sb.toString();
    }

    /** D-014: the day's Claude calls and cost, one line; the review of this day itself is not in it yet. */
    private String claudeCalls(Instant dayStart, Instant dayEnd) {
        if (claudeSpend == null) {
            return "";
        }
        try {
            return claudeSpend.line(dayStart, dayEnd) + "\n";
        } catch (RuntimeException e) {
            LOG.warn("Nightly review could not read the Claude spend: {}", e.getMessage());
            return "Claude calls: not available\n";
        }
    }

    private String tradesInR() {
        return ExpectancySection.format(Expectancy.of(tradeQuery.closedResultsR()), tradeQuery.closedWithoutRCount());
    }

    /** SB-035: held positions (quantity above zero) whose symbol has no stored guard, one line. */
    private String heldWithoutStop(Portfolio portfolio) {
        String prefix = "Held without a stop: ";
        if (source != PortfolioSource.PAPER) {
            return prefix + "not checked (portfolio source " + source
                    + "; stops guard paper-wallet positions only)\n";
        }
        if (guardStore == null) {
            return prefix + "not checked\n";
        }
        Set<String> guarded;
        try {
            guarded = guardStore.findAllGuards().stream().map(StoredGuard::secCode).collect(Collectors.toSet());
        } catch (Exception e) {
            LOG.warn("Nightly review could not read the stored guards: {}", e.getMessage());
            return prefix + "not checked (guards unreadable)\n";
        }
        String unguarded = portfolio.positions().stream()
                .filter(p -> p.quantity() != null && p.quantity().signum() > 0)
                .filter(p -> !guarded.contains(p.secCode()))
                .map(p -> p.secCode() + " (qty " + p.quantity().stripTrailingZeros().toPlainString() + ")")
                .collect(Collectors.joining(", "));
        return prefix + (unguarded.isEmpty() ? "none" : unguarded) + "\n";
    }

    /**
     * The average adverse slippage per fill, in the price currency: BUY {@code fill − ref}, SELL {@code ref − fill},
     * so a positive number always cost money. Two decimals; {@code none (no fills)} when there were no fills.
     */
    private static String avgSlippage(List<SlippageRow> rows) {
        if (rows.isEmpty()) {
            return "none (no fills)";
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (SlippageRow r : rows) {
            BigDecimal adverse = r.action() == Action.SELL
                    ? r.refPrice().subtract(r.fillPrice())
                    : r.fillPrice().subtract(r.refPrice());
            sum = sum.add(adverse);
        }
        return sum.divide(BigDecimal.valueOf(rows.size()), 2, RoundingMode.HALF_UP).toPlainString();
    }

    private void persist(LocalDate day, String review, String summary) {
        try {
            reviewStore.upsert(day, review, objectMapper.writeValueAsString(Map.of("summary", summary)));
        } catch (Exception e) {
            LOG.warn("Failed to store daily review: {}", e.getMessage());
        }
    }

    /**
     * The failure text the operator sees in a review message: the exception's message, or its simple class name
     * when the message is missing or blank. A database exception shows only its class: its message carries SQL or
     * a connection URL, which stays in the log (AUTO-20261216-2, as {@code LiveDecisionHandler.describe}). Shared
     * by the nightly and the weekly review.
     */
    static String reason(RuntimeException e) {
        if (e instanceof DataAccessException) {
            return "database error: " + e.getClass().getSimpleName() + ", details in the log";
        }
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private void push(String review) {
        send("Daily review\n" + review);
    }

    /** Sends {@code text} as is (split into Telegram-sized parts); without a bot or chat id it is only logged. */
    private void send(String text) {
        SignalBotTelegramBot activeBot = bot.getIfAvailable();
        if (activeBot == null || telegram.chatId() == null || telegram.chatId().isBlank()) {
            LOG.info("Nightly review (not pushed):\n{}", text);
            return;
        }
        List<String> parts = TelegramText.split(text);
        for (int i = 0; i < parts.size(); i++) {
            try {
                sender.send(activeBot, telegram.chatId(), parts.get(i));
            } catch (Exception e) {
                LOG.warn("Failed to push nightly review part {}/{}: {}; the remaining parts are not sent",
                        i + 1, parts.size(), e.getMessage());
                return;
            }
        }
    }
}
