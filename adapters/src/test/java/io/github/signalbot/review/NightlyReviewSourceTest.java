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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261213-10: under a file or private portfolio the nightly review names its source and does not compare
 * paper-wallet stop guards with real holdings; under PAPER it is unchanged.
 */
class NightlyReviewSourceTest {

    private static final String NOT_CHECKED_FILE =
            "Held without a stop: not checked (portfolio source FILE; stops guard paper-wallet positions only)\n";

    private final TradeQueryStore trades = mock(TradeQueryStore.class);
    private final ExecutionStore executions = mock(ExecutionStore.class);
    private final DailyReviewStore reviews = mock(DailyReviewStore.class);
    private final PositionGuardStore guards = mock(PositionGuardStore.class);
    private final ClaudeReviewer claude = mock(ClaudeReviewer.class);
    private final DailyPnlStore pnl = mock(DailyPnlStore.class);
    /** A file portfolio holding XYZ; the guard store has no guard for it. */
    private final PortfolioReader filePortfolio = () -> new Portfolio(
            List.of(held("XYZ", "10")), new BigDecimal("1000000"), Map.of(), Instant.EPOCH);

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
        when(botProvider.getIfAvailable()).thenReturn(null);
        when(reviewerProvider.getIfAvailable()).thenReturn(null);
    }

    private NightlyReviewJob job(PortfolioSource source) {
        return new NightlyReviewJob(filePortfolio, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                mock(TelegramSender.class), new TelegramProperties(false, null, null, null), new ObjectMapper(),
                guards, new PortfolioProperties(source, "portfolio.yml"));
    }

    private static Position held(String symbol, String qty) {
        BigDecimal q = new BigDecimal(qty);
        return new Position(symbol, null, Venue.US, q, q, new BigDecimal("100"), new BigDecimal("100"), Ccy.USD,
                new BigDecimal("50000"), BigDecimal.ZERO, BigDecimal.ZERO, false, false, Instant.EPOCH);
    }

    private String storedReview() {
        ArgumentCaptor<String> review = ArgumentCaptor.forClass(String.class);
        verify(reviews).upsert(any(), review.capture(), anyString());
        return review.getValue();
    }

    @Test
    void underAFileSourceTheSummaryNamesItAndSkipsTheHeldCheck() {
        job(PortfolioSource.FILE).run();

        String review = storedReview();
        assertTrue(review.startsWith("Source: FILE\nDate: "), review);
        assertTrue(review.contains(NOT_CHECKED_FILE), review);
        assertFalse(review.contains("XYZ (qty"), review);
        verify(guards, never()).findAllGuards();
    }

    @Test
    void underAPrivateSourceTheSummaryNamesIt() {
        job(PortfolioSource.PRIVATE).run();

        String review = storedReview();
        assertTrue(review.startsWith("Source: PRIVATE\nDate: "), review);
        assertTrue(review.contains("Held without a stop: not checked (portfolio source PRIVATE; "
                + "stops guard paper-wallet positions only)\n"), review);
        assertFalse(review.contains("XYZ (qty"), review);
    }

    @Test
    void claudeReceivesTheSourceAndTheReviewKeepsTheNotCheckedLine() {
        when(reviewerProvider.getIfAvailable()).thenReturn(claude);
        when(claude.review(anyString())).thenReturn("A quiet day.");

        job(PortfolioSource.FILE).run();

        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        verify(claude).review(input.capture());
        assertTrue(input.getValue().startsWith("Source: FILE\nDate: "), input.getValue());
        assertTrue(input.getValue().contains(NOT_CHECKED_FILE), input.getValue());
        String review = storedReview();
        assertTrue(review.startsWith("A quiet day."), review);
        assertTrue(review.contains(NOT_CHECKED_FILE), review);
    }

    @Test
    void underPaperThereIsNoSourceLineAndTheHeldCheckWorks() {
        job(PortfolioSource.PAPER).run();

        String review = storedReview();
        assertTrue(review.startsWith("Date: "), review);
        assertFalse(review.contains("Source:"), review);
        assertTrue(review.contains("Held without a stop: XYZ (qty 10)\n"), review);
    }

    @Test
    void aNullSourceBehavesAsPaper() {
        job(null).run();

        String review = storedReview();
        assertTrue(review.startsWith("Date: "), review);
        assertTrue(review.contains("Held without a stop: XYZ (qty 10)\n"), review);
    }
}
