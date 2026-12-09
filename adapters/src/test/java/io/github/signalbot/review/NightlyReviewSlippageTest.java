package io.github.signalbot.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.DailyReviewStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.SlippageRow;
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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The nightly review's average slippage is adverse for both sides: BUY fill − ref, SELL ref − fill. No live call. */
class NightlyReviewSlippageTest {

    private static final String LABEL =
            "Avg slippage against you (BUY fill − ref, SELL ref − fill, price currency): ";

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
        TradeQueryStore trades = mock(TradeQueryStore.class);
        when(trades.summariesBetween(any(), any())).thenReturn(List.of());
        when(trades.closedResultsR()).thenReturn(List.of());
        when(trades.closedWithoutRCount()).thenReturn(0L);
        when(executions.latenciesBetween(any(), any())).thenReturn(List.of());
        when(executions.countInStateBetween(any(ExecutionState.class), any(), any())).thenReturn(0);
        when(executions.feeTotalsBetween(any(), any())).thenReturn(new ExecutionStore.FeeTotals(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        when(reviewerProvider.getIfAvailable()).thenReturn(null);
        when(botProvider.getIfAvailable()).thenReturn(null);
        job = new NightlyReviewJob(portfolio, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                mock(TelegramSender.class), new TelegramProperties(false, null, null, null), new ObjectMapper());
    }

    private String storedReview() {
        ArgumentCaptor<String> review = ArgumentCaptor.forClass(String.class);
        verify(reviews).upsert(any(), review.capture(), anyString());
        return review.getValue();
    }

    private static SlippageRow row(Action action, String fill, String ref) {
        return new SlippageRow(action, new BigDecimal(fill), new BigDecimal(ref));
    }

    @Test
    void aBuyAboveAndASellBelowTheReferenceBothCountAgainstYou() {
        when(executions.slippageBetween(any(), any())).thenReturn(List.of(
                row(Action.BUY, "101", "100"), row(Action.SELL, "99", "100")));

        job.run();

        String review = storedReview();
        assertTrue(review.contains(LABEL + "1.00\n"), review);
    }

    @Test
    void aSellAboveTheReferenceIsInYourFavour() {
        when(executions.slippageBetween(any(), any())).thenReturn(List.of(
                row(Action.BUY, "100", "100"), row(Action.SELL, "101", "100")));

        job.run();

        String review = storedReview();
        assertTrue(review.contains(LABEL + "-0.50\n"), review);
    }

    @Test
    void noFillsIsNotZeroSlippage() {
        when(executions.slippageBetween(any(), any())).thenReturn(List.of());

        job.run();

        String review = storedReview();
        assertTrue(review.contains(LABEL + "none (no fills)\n"), review);
    }
}
