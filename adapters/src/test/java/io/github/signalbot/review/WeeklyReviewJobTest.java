package io.github.signalbot.review;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.signalbot.application.review.ClosedPositions;
import io.github.signalbot.application.review.WeeklyR;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.telegram.SignalBotTelegramBot;
import io.github.signalbot.telegram.TelegramSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SB-605: the weekly review message, from a fake store; no Claude, Telegram or database call. */
class WeeklyReviewJobTest {

    /** Sunday, the scheduled run's date; its week is Monday 2026-12-07 … Sunday 2026-12-13. */
    private static final LocalDate SUNDAY = LocalDate.of(2026, 12, 13);

    private final TradeQueryStore store = mock(TradeQueryStore.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SignalBotTelegramBot> botProvider = mock(ObjectProvider.class);

    private final Logger jobLogger = (Logger) LoggerFactory.getLogger(WeeklyReviewJob.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void attachLogs() {
        logs.start();
        jobLogger.addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        jobLogger.detachAppender(logs);
    }

    private static Instant almaty(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(WeeklyR.ZONE).toInstant();
    }

    private static WeeklyR.ClosedTrade trade(String exitAlmaty, String r) {
        return new WeeklyR.ClosedTrade(almaty(exitAlmaty), new BigDecimal(r));
    }

    private WeeklyReviewJob job(String chatId) {
        return new WeeklyReviewJob(store, botProvider, sender, new TelegramProperties(false, null, null, chatId));
    }

    private List<WeeklyR.ClosedTrade> thisWeekAndEarlier() {
        return List.of(
                trade("2026-12-01T21:00", "3.0000"),      // the week before: not in this week's numbers
                trade("2026-12-07T00:10", "2.0000"),      // Monday just after midnight: this week
                trade("2026-12-09T22:00", "-1.0000"),
                trade("2026-12-10T22:00", "-1.0000"),
                trade("2026-12-11T22:00", "1.5000"));
    }

    @Test
    void buildsTheMessageForTheLastFinishedWeek() {
        when(store.closedTradesR()).thenReturn(thisWeekAndEarlier());

        String text = job(null).message(SUNDAY);

        assertTrue(text.startsWith("Weekly review 2026-12-07 – 2026-12-13\n"), text);
        assertTrue(text.contains("Closed trades: 4, win rate 50 %, E = +0.38R, sum = +1.50R"), text);
        assertTrue(text.contains("Max drawdown 2.00R, longest losing streak 2"), text);
        assertTrue(text.contains("≤ −1R ██ 2"), text);
        assertTrue(text.contains("+1R…+2R █ 1"), text);
        assertTrue(text.contains("≥ +2R █ 1"), text);
        assertTrue(text.contains("All closed trades in R so far: 5"), text);
    }

    @Test
    void onAWeekdayTheLastFinishedWeekIsThePreviousOne() {
        when(store.closedTradesR()).thenReturn(thisWeekAndEarlier());

        String text = job(null).message(LocalDate.of(2026, 12, 16));

        assertTrue(text.startsWith("Weekly review 2026-12-07 – 2026-12-13\n"), text);
        assertTrue(text.contains("Closed trades: 4,"), text);
    }

    @Test
    void underTwentyTradesInAllSaysTooFewToJudge() {
        when(store.closedTradesR()).thenReturn(thisWeekAndEarlier());

        String text = job(null).message(SUNDAY);

        assertTrue(text.contains("too few trades to judge (5 of 20)"), text);
    }

    @Test
    void twentyTradesInAllAreEnoughToJudge() {
        List<WeeklyR.ClosedTrade> trades = new ArrayList<>();
        for (int day = 1; day <= 20; day++) {
            trades.add(trade(String.format("2026-11-%02dT22:00", day), "0.5000"));
        }
        trades.add(trade("2026-12-08T22:00", "1.0000"));
        when(store.closedTradesR()).thenReturn(trades);

        String text = job(null).message(SUNDAY);

        assertFalse(text.contains("too few trades to judge"), text);
        assertTrue(text.contains("Closed trades: 1,"), text);
    }

    @Test
    void aWeekWithoutTradesSaysSo() {
        when(store.closedTradesR()).thenReturn(List.of(trade("2026-12-01T21:00", "1.0000")));

        String text = job(null).message(SUNDAY);

        assertTrue(text.contains("No closed trades this week."), text);
        assertTrue(text.contains("too few trades to judge (1 of 20)"), text);
    }

    @Test
    void withoutBotOrChatIdTheMessageIsOnlyLogged() throws Exception {
        when(store.closedTradesR()).thenReturn(thisWeekAndEarlier());
        when(botProvider.getIfAvailable()).thenReturn(mock(SignalBotTelegramBot.class));

        job(null).review(SUNDAY);
        job(" ").review(SUNDAY);
        when(botProvider.getIfAvailable()).thenReturn(null);
        job("42").review(SUNDAY);

        verify(sender, never()).send(any(), anyString(), anyString());
        assertEquals(3, logs.list.stream()
                .filter(e -> e.getFormattedMessage().startsWith("Weekly review (not pushed):\nWeekly review 2026-12-07"))
                .count());
    }

    @Test
    void withBotAndChatIdTheMessageIsSent() throws Exception {
        when(store.closedTradesR()).thenReturn(thisWeekAndEarlier());
        SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);
        when(botProvider.getIfAvailable()).thenReturn(bot);

        String expected = job("42").message(SUNDAY);

        job("42").review(SUNDAY);

        verify(sender).send(eq(bot), eq("42"), eq(expected));
    }

    @Test
    void aStoreFailureIsAWarningLineNotAnException() {
        when(store.closedTradesR()).thenThrow(new IllegalStateException("db down"));

        String text = job(null).message(SUNDAY);

        assertTrue(text.contains("⚠ closed trades not available: db down"), text);
        assertFalse(text.contains("too few trades"), text);
    }

    @Test
    void scheduledSunday2000AlmatyFromAProperty() throws Exception {
        Scheduled s = WeeklyReviewJob.class.getMethod("runScheduled").getAnnotation(Scheduled.class);

        assertEquals("${signalbot.trigger.weekly-review-cron:0 0 20 * * SUN}", s.cron());
        assertEquals("Asia/Almaty", s.zone());
        assertEquals(null, WeeklyReviewJob.class.getMethod("review", LocalDate.class).getAnnotation(Scheduled.class));
    }

    @Test
    void closingSellCarriesTheExitTimeAndThePositionsR() {
        List<ClosedPositions.Fill> fills = List.of(
                new ClosedPositions.Fill("AAA", Action.BUY, new BigDecimal("10"), null),
                new ClosedPositions.Fill("BBB", Action.BUY, new BigDecimal("5"), null),
                new ClosedPositions.Fill("AAA", Action.SELL, new BigDecimal("4"), new BigDecimal("0.5000")),
                new ClosedPositions.Fill("BBB", Action.SELL, new BigDecimal("5"), null),
                new ClosedPositions.Fill("AAA", Action.SELL, new BigDecimal("6"), new BigDecimal("1.2500")));
        List<Instant> at = List.of(Instant.parse("2026-12-07T15:00:00Z"), Instant.parse("2026-12-07T16:00:00Z"),
                Instant.parse("2026-12-08T15:00:00Z"), Instant.parse("2026-12-09T15:00:00Z"),
                Instant.parse("2026-12-10T15:00:00Z"));

        List<WeeklyR.ClosedTrade> trades = TradeQueryStore.closedTrades(fills, at);

        assertEquals(List.of(new WeeklyR.ClosedTrade(Instant.parse("2026-12-10T15:00:00Z"), new BigDecimal("1.7500"))),
                trades);
        assertEquals(ClosedPositions.of(fills).results(), trades.stream().map(WeeklyR.ClosedTrade::r).toList());
    }

    @Test
    void closedTradesRejectsListsOfDifferentSize() {
        assertThrows(IllegalArgumentException.class, () -> TradeQueryStore.closedTrades(
                List.of(new ClosedPositions.Fill("AAA", Action.BUY, BigDecimal.ONE, null)), List.of()));
    }

    @Test
    void anExitAfterTheSundayRunIsReportedByTheNextRun() {
        // Run 2026-12-13 20:00 Almaty reviewed week 12-07..12-13; the 21:00 exit belongs to that week but came late.
        when(store.closedTradesR()).thenReturn(List.of(
                trade("2026-12-13T19:59", "1.0000"),      // before the run: already in last week's review
                trade("2026-12-13T21:00", "-1.0000"),     // after the run: late
                trade("2026-12-13T23:59", "2.5000"),      // after the run: late
                trade("2026-12-14T00:00", "0.5000")));    // Monday: this week

        String text = job(null).message(LocalDate.of(2026, 12, 20));

        assertTrue(text.startsWith("Weekly review 2026-12-14 – 2026-12-20\n"), text);
        assertTrue(text.contains("Closed after last week's review (since 2026-12-13 20:00): 2, sum = +1.50R\n"), text);
        assertTrue(text.contains("Closed trades: 1, win rate 100 %, E = +0.50R, sum = +0.50R"), text);
    }

    @Test
    void anExitExactlyAtTheRunTimeCountsAsLate() {
        when(store.closedTradesR()).thenReturn(List.of(trade("2026-12-13T20:00", "-1.0000")));

        String text = job(null).message(LocalDate.of(2026, 12, 20));

        assertTrue(text.contains("Closed after last week's review (since 2026-12-13 20:00): 1, sum = -1.00R"), text);
        assertTrue(text.contains("No closed trades this week."), text);
    }

    @Test
    void noLateExitsNoLateLine() {
        when(store.closedTradesR()).thenReturn(thisWeekAndEarlier());

        assertFalse(job(null).message(SUNDAY).contains("Closed after last week's review"));
    }

    @Test
    void theLateWindowFollowsTheCronProperty() {
        when(store.closedTradesR()).thenReturn(List.of(
                trade("2026-12-13T21:00", "1.0000"),
                trade("2026-12-13T22:30", "2.0000")));
        TelegramProperties noChat = new TelegramProperties(false, null, null, null);

        String at22 = new WeeklyReviewJob(store, botProvider, sender, noChat, "0 0 22 * * SUN")
                .message(LocalDate.of(2026, 12, 20));
        String monday = new WeeklyReviewJob(store, botProvider, sender, noChat, "0 0 9 * * MON")
                .message(LocalDate.of(2026, 12, 21));

        assertTrue(at22.contains("Closed after last week's review (since 2026-12-13 22:00): 1, sum = +2.00R"), at22);
        assertFalse(monday.contains("Closed after last week's review"), monday);
    }

    private static List<WeeklyR.ClosedTrade> novemberTradesPlusOneThisWeek(int november) {
        List<WeeklyR.ClosedTrade> trades = new ArrayList<>();
        for (int day = 1; day < november; day++) {
            trades.add(trade(String.format("2026-11-%02dT22:00", day), "0.5000"));
        }
        trades.add(trade("2026-12-08T22:00", "1.0000"));
        return trades;
    }

    @Test
    void exactlyTwentyTradesInAllAreEnoughToJudge() {
        when(store.closedTradesR()).thenReturn(novemberTradesPlusOneThisWeek(20));

        String text = job(null).message(SUNDAY);

        assertTrue(text.contains("All closed trades in R so far: 20\n"), text);
        assertFalse(text.contains("too few trades to judge"), text);
    }

    @Test
    void nineteenTradesInAllAreTooFewToJudge() {
        when(store.closedTradesR()).thenReturn(novemberTradesPlusOneThisWeek(19));

        String text = job(null).message(SUNDAY);

        assertTrue(text.contains("All closed trades in R so far: 19\n"), text);
        assertTrue(text.contains("too few trades to judge (19 of 20)"), text);
    }

    @Test
    void eachClosingSellIsPairedWithItsOwnPositionsR() {
        List<ClosedPositions.Fill> fills = List.of(
                new ClosedPositions.Fill("AAA", Action.BUY, new BigDecimal("10"), null),
                new ClosedPositions.Fill("BBB", Action.BUY, new BigDecimal("5"), null),
                new ClosedPositions.Fill("CCC", Action.BUY, new BigDecimal("2"), null),
                new ClosedPositions.Fill("BBB", Action.SELL, new BigDecimal("5"), new BigDecimal("-1.0000")),
                new ClosedPositions.Fill("CCC", Action.SELL, new BigDecimal("2"), new BigDecimal("0.4000")),
                new ClosedPositions.Fill("AAA", Action.SELL, new BigDecimal("10"), new BigDecimal("2.5000")));
        List<Instant> at = List.of(Instant.parse("2026-12-07T15:00:00Z"), Instant.parse("2026-12-07T16:00:00Z"),
                Instant.parse("2026-12-07T17:00:00Z"), Instant.parse("2026-12-08T15:00:00Z"),
                Instant.parse("2026-12-09T15:00:00Z"), Instant.parse("2026-12-10T15:00:00Z"));

        List<WeeklyR.ClosedTrade> trades = TradeQueryStore.closedTrades(fills, at);

        assertEquals(List.of(
                new WeeklyR.ClosedTrade(Instant.parse("2026-12-08T15:00:00Z"), new BigDecimal("-1.0000")),
                new WeeklyR.ClosedTrade(Instant.parse("2026-12-09T15:00:00Z"), new BigDecimal("0.4000")),
                new WeeklyR.ClosedTrade(Instant.parse("2026-12-10T15:00:00Z"), new BigDecimal("2.5000"))), trades);
    }

    @Test
    void onAWeekdayExitsOfTheRunningWeekStayOutOfLastWeeksNumbersAndHistogram() {
        List<WeeklyR.ClosedTrade> trades = new ArrayList<>(thisWeekAndEarlier());
        trades.add(trade("2026-12-14T10:00", "0.5000"));      // Monday of the running week
        trades.add(trade("2026-12-15T22:00", "-0.5000"));     // Tuesday of the running week
        when(store.closedTradesR()).thenReturn(trades);

        String text = job(null).message(LocalDate.of(2026, 12, 16));

        assertTrue(text.startsWith("Weekly review 2026-12-07 – 2026-12-13\n"), text);
        assertTrue(text.contains("Closed trades: 4, win rate 50 %, E = +0.38R, sum = +1.50R"), text);
        assertTrue(text.contains("≤ −1R ██ 2"), text);
        assertFalse(text.contains("−1R…0 █"), text);
        assertFalse(text.contains("0…+1R █"), text);
        assertTrue(text.contains("+1R…+2R █ 1"), text);
        assertTrue(text.contains("≥ +2R █ 1"), text);
    }
}
