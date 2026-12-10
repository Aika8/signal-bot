package io.github.signalbot.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.DailyReviewStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.telegram.SignalBotTelegramBot;
import io.github.signalbot.telegram.TelegramSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** AUTO-20261207-4: a review that cannot be built is reported in one message, not lost in a thrown exception. */
class NightlyReviewFailureTest {

    private static final String CHAT = "42";

    private final TradeQueryStore trades = mock(TradeQueryStore.class);
    private final ExecutionStore executions = mock(ExecutionStore.class);
    private final DailyReviewStore reviews = mock(DailyReviewStore.class);
    private final PositionGuardStore guards = mock(PositionGuardStore.class);
    private final ClaudeReviewer claude = mock(ClaudeReviewer.class);
    private final DailyPnlStore pnl = mock(DailyPnlStore.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ClaudeReviewer> reviewerProvider = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SignalBotTelegramBot> botProvider = mock(ObjectProvider.class);

    @BeforeEach
    void setUp() {
        when(pnl.realizedOn(any())).thenReturn(BigDecimal.ZERO);
        when(executions.latenciesBetween(any(), any())).thenReturn(List.of());
        when(executions.slippageBetween(any(), any())).thenReturn(List.of());
        when(executions.countInStateBetween(any(ExecutionState.class), any(), any())).thenReturn(0);
        when(executions.feeTotalsBetween(any(), any())).thenReturn(new ExecutionStore.FeeTotals(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        when(trades.summariesBetween(any(), any())).thenReturn(List.of());
        when(trades.closedResultsR()).thenReturn(List.of());
        when(trades.closedWithoutRCount()).thenReturn(0L);
        when(guards.findAllGuards()).thenReturn(List.of());
        when(botProvider.getIfAvailable()).thenReturn(bot);
        when(reviewerProvider.getIfAvailable()).thenReturn(claude);
    }

    private NightlyReviewJob job(PortfolioReader portfolio, String chatId) {
        TelegramProperties telegram = new TelegramProperties(true, "token", "bot", chatId);
        return new NightlyReviewJob(portfolio, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                sender, telegram, new ObjectMapper(), guards);
    }

    private static PortfolioReader failing(RuntimeException e) {
        return () -> {
            throw e;
        };
    }

    private static String today() {
        return LocalDate.now(ZoneId.of("Asia/Almaty")).toString();
    }

    @Test
    void aFailedPortfolioReadSendsOneMessageAndStoresNothing() throws Exception {
        NightlyReviewJob job = job(failing(new SourceFailureException("alpaca", "down")), CHAT);

        assertDoesNotThrow(job::run);

        verify(sender, times(1)).send(any(), anyString(), anyString());
        verify(sender).send(bot, CHAT,
                "Daily review " + today() + " could not be built: alpaca: down. Nothing stored; see the log.");
        verify(reviews, never()).upsert(any(), anyString(), anyString());
        verifyNoInteractions(claude);
    }

    @Test
    void aBlankMessageShowsTheExceptionsSimpleClassName() throws Exception {
        NightlyReviewJob job = job(failing(new IllegalStateException("  ")), CHAT);

        assertDoesNotThrow(job::run);

        verify(sender).send(bot, CHAT,
                "Daily review " + today() + " could not be built: IllegalStateException. Nothing stored; see the log.");
        verify(reviews, never()).upsert(any(), anyString(), anyString());
    }

    @Test
    void aMissingMessageShowsTheExceptionsSimpleClassName() throws Exception {
        NightlyReviewJob job = job(failing(new IllegalStateException()), CHAT);

        assertDoesNotThrow(job::run);

        verify(sender).send(bot, CHAT,
                "Daily review " + today() + " could not be built: IllegalStateException. Nothing stored; see the log.");
    }

    @Test
    void aFailedStoreReadIsReportedTheSameWay() throws Exception {
        when(executions.latenciesBetween(any(), any())).thenThrow(new IllegalStateException("db down"));
        PortfolioReader empty = () -> new Portfolio(List.of(), new BigDecimal("1000000"), Map.of(), Instant.EPOCH);

        assertDoesNotThrow(job(empty, CHAT)::run);

        verify(sender, times(1)).send(any(), anyString(), anyString());
        verify(sender).send(bot, CHAT,
                "Daily review " + today() + " could not be built: db down. Nothing stored; see the log.");
        verify(reviews, never()).upsert(any(), anyString(), anyString());
    }

    @Test
    void withoutAChatIdTheFailureIsOnlyLogged() {
        NightlyReviewJob job = job(failing(new SourceFailureException("alpaca", "down")), " ");

        assertDoesNotThrow(job::run);

        verifyNoInteractions(sender);
        verify(reviews, never()).upsert(any(), anyString(), anyString());
    }
}
