package io.github.signalbot.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.DailyReviewStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.telegram.SignalBotTelegramBot;
import io.github.signalbot.telegram.TelegramSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261213-6: the scheduled review runs after the Almaty day it reports, so no fill falls between two reviews.
 * No Claude, Telegram or database call.
 */
class NightlyReviewWholeDayTest {

    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    private final TradeQueryStore trades = mock(TradeQueryStore.class);
    private final ExecutionStore executions = mock(ExecutionStore.class);
    private final DailyReviewStore reviews = mock(DailyReviewStore.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ClaudeReviewer> reviewerProvider = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SignalBotTelegramBot> botProvider = mock(ObjectProvider.class);

    private NightlyReviewJob job;

    @BeforeEach
    void setUp() {
        PortfolioReader portfolio = () -> new Portfolio(List.of(), new BigDecimal("1000000"), Map.of(), Instant.EPOCH);
        DailyPnlStore pnl = mock(DailyPnlStore.class);
        when(pnl.realizedOn(any())).thenReturn(BigDecimal.ZERO);
        when(executions.latenciesBetween(any(), any())).thenReturn(List.of());
        when(executions.slippageBetween(any(), any())).thenReturn(List.of());
        when(executions.countInStateBetween(any(ExecutionState.class), any(), any())).thenReturn(0);
        when(executions.feeTotalsBetween(any(), any())).thenReturn(new ExecutionStore.FeeTotals(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        when(trades.summariesBetween(any(), any())).thenReturn(List.of());
        when(trades.closedResultsR()).thenReturn(List.of());
        when(trades.closedWithoutRCount()).thenReturn(0L);
        when(reviewerProvider.getIfAvailable()).thenReturn(null);
        when(botProvider.getIfAvailable()).thenReturn(null);
        job = new NightlyReviewJob(portfolio, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                mock(TelegramSender.class), new TelegramProperties(false, null, null, null), new ObjectMapper());
    }

    @Test
    void theScheduledMethodRunsAtFivePastMidnightAlmaty() throws Exception {
        List<Method> scheduled = Arrays.stream(NightlyReviewJob.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(Scheduled.class))
                .toList();

        assertEquals(1, scheduled.size(), scheduled.toString());
        Method method = scheduled.get(0);
        assertEquals("runForPreviousDay", method.getName());
        Scheduled annotation = method.getAnnotation(Scheduled.class);
        assertEquals("${signalbot.trigger.nightly-review-cron:0 5 0 * * *}", annotation.cron());
        assertEquals("Asia/Almaty", annotation.zone());
        assertNull(NightlyReviewJob.class.getMethod("run").getAnnotation(Scheduled.class));
    }

    @Test
    void theScheduledRunReviewsTheWholeDayThatJustEnded() {
        LocalDate before = LocalDate.now(ALMATY).minusDays(1);
        job.runForPreviousDay();
        LocalDate after = LocalDate.now(ALMATY).minusDays(1);

        assertReviewed(before, after);
    }

    @Test
    void runStillReviewsToday() {
        LocalDate before = LocalDate.now(ALMATY);
        job.run();
        LocalDate after = LocalDate.now(ALMATY);

        assertReviewed(before, after);
    }

    /** The stored day is the expected one (either bound, should the test straddle midnight) and the window is it. */
    private void assertReviewed(LocalDate before, LocalDate after) {
        ArgumentCaptor<LocalDate> day = ArgumentCaptor.forClass(LocalDate.class);
        verify(reviews).upsert(day.capture(), anyString(), anyString());
        LocalDate reviewed = day.getValue();
        assertTrue(reviewed.equals(before) || reviewed.equals(after), reviewed + " not in " + before + ".." + after);

        Instant start = reviewed.atStartOfDay(ALMATY).toInstant();
        Instant end = reviewed.plusDays(1).atStartOfDay(ALMATY).toInstant();
        verify(executions).latenciesBetween(start, end);
        verify(trades).summariesBetween(start, end);
    }
}
