package io.github.signalbot.review;

import io.github.signalbot.application.review.RHistogram;
import io.github.signalbot.application.review.WeeklyR;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.result.ResultReport;
import io.github.signalbot.telegram.SignalBotTelegramBot;
import io.github.signalbot.telegram.TelegramSender;
import io.github.signalbot.telegram.TelegramText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Optional;

/**
 * Weekly review (SB-605): the numbers in R of the last finished week, computed by code only ({@link WeeklyR},
 * {@link RHistogram}); no Claude call. Pushed to Telegram, or only logged without a bot or chat id.
 *
 * <p>The last finished week is the ISO week (Monday to Sunday, Almaty) of the latest Sunday on or before the run's
 * Almaty date: on the scheduled Sunday 20:00 run that is the week ending that day. Paper SELLs fill at any hour, so
 * a position can still close on that Sunday after the run; such exits belong to that week ({@link WeeklyR}) but no
 * week's numbers showed them, so the next run reports them in a line of their own ("closed after last week's
 * review"), from the first scheduled run on the previous Sunday (same cron) to that Sunday's end.
 */
@Component
public class WeeklyReviewJob {

    private static final Logger LOG = LoggerFactory.getLogger(WeeklyReviewJob.class);

    private final TradeQueryStore tradeQuery;
    private final ObjectProvider<SignalBotTelegramBot> bot;
    private final TelegramSender sender;
    private final TelegramProperties telegram;
    private final CronExpression schedule;
    /** The result next to SPY (D-019); {@code null} = not wired, no such section. */
    private final ResultReport resultReport;

    /** The default schedule, Sunday 20:00 Almaty. */
    static final String DEFAULT_CRON = "0 0 20 * * SUN";

    public WeeklyReviewJob(TradeQueryStore tradeQuery, ObjectProvider<SignalBotTelegramBot> bot,
                           TelegramSender sender, TelegramProperties telegram) {
        this(tradeQuery, bot, sender, telegram, DEFAULT_CRON);
    }

    public WeeklyReviewJob(TradeQueryStore tradeQuery, ObjectProvider<SignalBotTelegramBot> bot,
                           TelegramSender sender, TelegramProperties telegram,
                           String cron) {
        this(tradeQuery, bot, sender, telegram, cron, null);
    }

    @Autowired
    public WeeklyReviewJob(TradeQueryStore tradeQuery, ObjectProvider<SignalBotTelegramBot> bot,
                           TelegramSender sender, TelegramProperties telegram,
                           @Value("${signalbot.trigger.weekly-review-cron:" + DEFAULT_CRON + "}") String cron,
                           ResultReport resultReport) {
        this.tradeQuery = tradeQuery;
        this.bot = bot;
        this.sender = sender;
        this.telegram = telegram;
        this.schedule = CronExpression.parse(cron);
        this.resultReport = resultReport;
    }

    /** Reviews the week that ends today (scheduled Sunday 20:00 Almaty). */
    @Scheduled(cron = "${signalbot.trigger.weekly-review-cron:" + DEFAULT_CRON + "}", zone = "Asia/Almaty")
    public void runScheduled() {
        review(LocalDate.now(WeeklyR.ZONE));
    }

    /** Builds and pushes the review of the last finished week as of the Almaty date {@code today}. */
    public void review(LocalDate today) {
        send(message(today));
    }

    /** The review text of the last finished week as of the Almaty date {@code today}. */
    public String message(LocalDate today) {
        LocalDate weekEnd = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
        LocalDate weekStart = weekEnd.minusDays(6);
        StringBuilder sb = new StringBuilder("Weekly review ").append(weekStart).append(" – ").append(weekEnd)
                .append('\n');
        List<WeeklyR.ClosedTrade> all;
        try {
            all = tradeQuery.closedTradesR();
        } catch (RuntimeException e) {
            LOG.warn("Weekly review: closed trades not available: {}", e.getMessage());
            return sb.append("⚠ closed trades not available: ").append(NightlyReviewJob.reason(e)).toString();
        }
        Optional<WeeklyR.Week> week = WeeklyR.of(all).stream()
                .filter(w -> w.weekStart().equals(weekStart))
                .findFirst();
        if (week.isEmpty()) {
            sb.append("No closed trades this week.\n");
        } else {
            WeeklyR.Week w = week.get();
            sb.append("Closed trades: ").append(w.n())
                    .append(", win rate ").append(percent(w.winRate()))
                    .append(" %, E = ").append(signed(w.expectancy()))
                    .append("R, sum = ").append(signed(w.sumR())).append("R\n")
                    .append("Max drawdown ").append(r(w.maxDrawdownR()))
                    .append("R, longest losing streak ").append(w.longestLosingStreak()).append('\n');
            List<BigDecimal> rs = all.stream()
                    .filter(t -> !t.exitAt().atZone(WeeklyR.ZONE).toLocalDate().isBefore(weekStart)
                            && !t.exitAt().atZone(WeeklyR.ZONE).toLocalDate().isAfter(weekEnd))
                    .map(WeeklyR.ClosedTrade::r)
                    .toList();
            sb.append(RHistogram.of(rs).toText()).append('\n');
        }
        lateLine(all, weekStart).ifPresent(sb::append);
        sb.append("All closed trades in R so far: ").append(all.size()).append('\n');
        if (all.size() < ExpectancySection.MIN_TRADES_TO_JUDGE) {
            sb.append("too few trades to judge (").append(all.size()).append(" of ")
                    .append(ExpectancySection.MIN_TRADES_TO_JUDGE).append(")\n");
        }
        if (resultReport != null) {
            sb.append(resultReport.section());
        }
        return sb.toString();
    }

    /**
     * The previous week's exits after its review: from the first scheduled run on the Sunday before
     * {@code weekStart} (inclusive) to {@code weekStart} 00:00 Almaty (exclusive). Empty when there are none or
     * when the schedule has no run that Sunday.
     */
    private Optional<String> lateLine(List<WeeklyR.ClosedTrade> all, LocalDate weekStart) {
        ZonedDateTime end = weekStart.atStartOfDay(WeeklyR.ZONE);
        ZonedDateTime lastRun = schedule.next(end.minusDays(1).minusNanos(1));
        if (lastRun == null || !lastRun.isBefore(end)) {
            return Optional.empty();
        }
        Instant from = lastRun.toInstant();
        Instant to = end.toInstant();
        List<BigDecimal> late = all.stream()
                .filter(t -> !t.exitAt().isBefore(from) && t.exitAt().isBefore(to))
                .map(WeeklyR.ClosedTrade::r)
                .toList();
        if (late.isEmpty()) {
            return Optional.empty();
        }
        BigDecimal sum = late.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return Optional.of("Closed after last week's review (since " + lastRun.toLocalDate() + " "
                + lastRun.format(DateTimeFormatter.ofPattern("HH:mm")) + "): " + late.size()
                + ", sum = " + signed(sum) + "R\n");
    }

    private static String percent(BigDecimal fraction) {
        return fraction.movePointRight(2).setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    private static String r(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String signed(BigDecimal value) {
        String s = r(value);
        return value.setScale(2, RoundingMode.HALF_UP).signum() > 0 ? "+" + s : s;
    }

    /** Sends {@code text} split into Telegram-sized parts; without a bot or chat id it is only logged. */
    private void send(String text) {
        SignalBotTelegramBot activeBot = bot.getIfAvailable();
        if (activeBot == null || telegram.chatId() == null || telegram.chatId().isBlank()) {
            LOG.info("Weekly review (not pushed):\n{}", text);
            return;
        }
        List<String> parts = TelegramText.split(text);
        for (int i = 0; i < parts.size(); i++) {
            try {
                sender.send(activeBot, telegram.chatId(), parts.get(i));
            } catch (Exception e) {
                LOG.warn("Failed to push weekly review part {}/{}: {}; the remaining parts are not sent",
                        i + 1, parts.size(), e.getMessage());
                return;
            }
        }
    }
}
