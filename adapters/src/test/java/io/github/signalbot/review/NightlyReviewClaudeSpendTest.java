package io.github.signalbot.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.decision.ClaudeSpend;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-014: the nightly review shows the reviewed day's Claude calls and cost. */
class NightlyReviewClaudeSpendTest {

    private final TradeQueryStore trades = mock(TradeQueryStore.class);
    private final ExecutionStore executions = mock(ExecutionStore.class);
    private final DailyReviewStore reviews = mock(DailyReviewStore.class);
    private final ClaudeSpend spend = mock(ClaudeSpend.class);
    private final DailyPnlStore pnl = mock(DailyPnlStore.class);
    private final PortfolioReader portfolio =
            () -> new Portfolio(List.of(), new BigDecimal("1000000"), Map.of(), Instant.EPOCH);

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
        when(botProvider.getIfAvailable()).thenReturn(null);
        when(reviewerProvider.getIfAvailable()).thenReturn(null);
    }

    private String review() {
        new NightlyReviewJob(portfolio, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                mock(TelegramSender.class), new TelegramProperties(false, null, null, null), new ObjectMapper(),
                null, null, spend).review(LocalDate.of(2026, 12, 30));
        ArgumentCaptor<String> review = ArgumentCaptor.forClass(String.class);
        verify(reviews).upsert(any(), review.capture(), anyString());
        return review.getValue();
    }

    @Test
    void theLineCoversTheReviewedAlmatyDay() {
        when(spend.line(Instant.parse("2026-12-29T19:00:00Z"), Instant.parse("2026-12-30T19:00:00Z")))
                .thenReturn("Claude calls: 12, cost 0.41 USD");
        String review = review();
        assertTrue(review.contains("\nClaude calls: 12, cost 0.41 USD\n"), review);
    }

    @Test
    void anUnreadableSpendDoesNotLoseTheReview() {
        when(spend.line(any(), any())).thenThrow(new IllegalStateException("down"));
        String review = review();
        assertTrue(review.contains("\nClaude calls: not available\n"), review);
    }
}
