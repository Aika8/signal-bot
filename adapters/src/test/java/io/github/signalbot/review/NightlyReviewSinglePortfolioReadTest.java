package io.github.signalbot.review;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.PortfolioReader;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUTO-20261128-2: one review reads the portfolio once; the total and the held check rest on that one snapshot. */
class NightlyReviewSinglePortfolioReadTest {

    private final PortfolioReader portfolio = mock(PortfolioReader.class);
    private final TradeQueryStore trades = mock(TradeQueryStore.class);
    private final ExecutionStore executions = mock(ExecutionStore.class);
    private final DailyReviewStore reviews = mock(DailyReviewStore.class);
    private final PositionGuardStore guards = mock(PositionGuardStore.class);
    private final DailyPnlStore pnl = mock(DailyPnlStore.class);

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
        when(guards.findAllGuards()).thenReturn(List.of());
    }

    private NightlyReviewJob job(PortfolioSource source) {
        return new NightlyReviewJob(portfolio, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                mock(TelegramSender.class), new TelegramProperties(false, null, null, null), new ObjectMapper(),
                guards, new PortfolioProperties(source, "portfolio.yml"));
    }

    private static Portfolio snapshot(String total, String symbol) {
        BigDecimal q = BigDecimal.TEN;
        Position p = new Position(symbol, null, Venue.US, q, q, new BigDecimal("100"), new BigDecimal("100"),
                Ccy.USD, new BigDecimal("50000"), BigDecimal.ZERO, BigDecimal.ZERO, false, false, Instant.EPOCH);
        return new Portfolio(List.of(p), new BigDecimal(total), Map.of(), Instant.EPOCH);
    }

    private String storedReview() {
        ArgumentCaptor<String> review = ArgumentCaptor.forClass(String.class);
        verify(reviews).upsert(any(), review.capture(), anyString());
        return review.getValue();
    }

    @Test
    void aPaperReviewReadsThePortfolioExactlyOnce() {
        when(portfolio.read()).thenReturn(snapshot("1000000", "XYZ"));

        job(PortfolioSource.PAPER).run();

        verify(portfolio, times(1)).read();
    }

    @Test
    void theTotalAndTheHeldLineComeFromTheSameSnapshot() {
        when(portfolio.read()).thenReturn(snapshot("1000000", "XYZ"), snapshot("2000000", "ABC"));

        job(PortfolioSource.PAPER).run();

        String review = storedReview();
        assertTrue(review.contains("Portfolio total: 1000000 KZT\n"), review);
        assertTrue(review.contains("Held without a stop: XYZ (qty 10)\n"), review);
    }

    @Test
    void aFileSourceReviewAlsoReadsThePortfolioOnce() {
        when(portfolio.read()).thenReturn(snapshot("1000000", "XYZ"));

        job(PortfolioSource.FILE).run();

        verify(portfolio, times(1)).read();
    }

    @Test
    void anUnreadableGuardStoreStillReadsThePortfolioOnce() {
        when(portfolio.read()).thenReturn(snapshot("1000000", "XYZ"));
        when(guards.findAllGuards()).thenThrow(new IllegalStateException("db down"));

        job(PortfolioSource.PAPER).run();

        verify(portfolio, times(1)).read();
        assertTrue(storedReview().contains("Portfolio total: 1000000 KZT\n"), storedReview());
    }
}
