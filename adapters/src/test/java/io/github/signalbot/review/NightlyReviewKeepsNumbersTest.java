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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261213-5: with Claude enabled, the stored and pushed review keeps every computed summary line after
 * Claude's written text; without a reviewer it is exactly the summary. No Claude, Telegram or database call.
 */
class NightlyReviewKeepsNumbersTest {

    private static final String CHAT = "42";
    private static final String TRADE = "SELL AAPL x5 @ 120 (realized 21000 KZT)";
    private static final List<String> MARKERS = List.of(
            "Portfolio total: ", "Realized P&L today: ", "Fills: ", "Fees KZT (", TRADE,
            "Held without a stop: ", "Trades in R");

    private final DailyReviewStore reviews = mock(DailyReviewStore.class);
    private final ClaudeReviewer claude = mock(ClaudeReviewer.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ClaudeReviewer> reviewerProvider = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SignalBotTelegramBot> botProvider = mock(ObjectProvider.class);

    private NightlyReviewJob job;

    @BeforeEach
    void setUp() {
        PortfolioReader portfolio = () -> new Portfolio(List.of(), new BigDecimal("5250000"), Map.of(), Instant.EPOCH);
        DailyPnlStore pnl = mock(DailyPnlStore.class);
        when(pnl.realizedOn(any())).thenReturn(new BigDecimal("1234.5"));
        ExecutionStore executions = mock(ExecutionStore.class);
        when(executions.latenciesBetween(any(), any())).thenReturn(List.of());
        when(executions.slippageBetween(any(), any())).thenReturn(List.of());
        when(executions.countInStateBetween(any(ExecutionState.class), any(), any())).thenReturn(0);
        when(executions.feeTotalsBetween(any(), any())).thenReturn(new ExecutionStore.FeeTotals(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        TradeQueryStore trades = mock(TradeQueryStore.class);
        when(trades.summariesBetween(any(), any())).thenReturn(List.of(TRADE));
        when(trades.closedResultsR()).thenReturn(List.of());
        when(trades.closedWithoutRCount()).thenReturn(0L);
        when(botProvider.getIfAvailable()).thenReturn(bot);
        job = new NightlyReviewJob(portfolio, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                sender, new TelegramProperties(true, "token", "bot", CHAT), new ObjectMapper());
    }

    private String storedReview() {
        ArgumentCaptor<String> review = ArgumentCaptor.forClass(String.class);
        verify(reviews).upsert(any(), review.capture(), anyString());
        return review.getValue();
    }

    private String storedSummary() throws Exception {
        ArgumentCaptor<String> metadata = ArgumentCaptor.forClass(String.class);
        verify(reviews).upsert(any(), anyString(), metadata.capture());
        return new ObjectMapper().readTree(metadata.getValue()).get("summary").asText();
    }

    private String pushedText() throws Exception {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sender).send(eq(bot), eq(CHAT), text.capture());
        return text.getValue();
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void claudeReviewIsFollowedByEveryComputedLineOnce() throws Exception {
        when(reviewerProvider.getIfAvailable()).thenReturn(claude);
        when(claude.review(anyString())).thenReturn("A quiet day.");

        job.run();

        String review = storedReview();
        assertTrue(review.startsWith("A quiet day."), review);
        for (String marker : MARKERS) {
            assertEquals(1, occurrences(review, marker), marker + " in:\n" + review);
        }
        assertTrue(review.contains("5250000"), review);
        assertTrue(review.contains("1234.5"), review);
        String pushed = pushedText();
        assertEquals("Daily review\n" + review, pushed);
    }

    @Test
    void withoutReviewerTheReviewIsExactlyTheSummary() throws Exception {
        when(reviewerProvider.getIfAvailable()).thenReturn(null);

        job.run();

        String review = storedReview();
        assertEquals(storedSummary(), review);
        for (String marker : MARKERS) {
            assertEquals(1, occurrences(review, marker), marker + " in:\n" + review);
        }
        assertEquals("Daily review\n" + review, pushedText());
    }
}
