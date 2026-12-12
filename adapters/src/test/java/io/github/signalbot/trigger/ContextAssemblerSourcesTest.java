package io.github.signalbot.trigger;

import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.CashReader;
import io.github.signalbot.domain.port.MarketDataFeed;
import io.github.signalbot.domain.port.NewsFeed;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Every configured source that fails becomes a {@link SourceFailureException} naming that source (SB-223). */
class ContextAssemblerSourcesTest {

    private final PortfolioReader portfolio = mock(PortfolioReader.class);
    private final CashReader cash = mock(CashReader.class);
    private final MarketDataFeed market = mock(MarketDataFeed.class);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    private ContextAssembler assembler(MarketDataFeed m) {
        return new ContextAssembler(portfolio, cash, provider(m), provider((NewsFeed) null));
    }

    private void healthyPortfolioAndCash() {
        when(portfolio.read()).thenReturn(new Portfolio(List.of(), BigDecimal.TEN, Map.of(), Instant.now()));
        when(cash.read()).thenReturn(List.of());
    }

    @Test
    void failingPortfolioReaderIsAPortfolioSourceFailure() {
        RuntimeException cause = new RuntimeException("file unreadable");
        when(portfolio.read()).thenThrow(cause);
        when(cash.read()).thenReturn(List.of());

        var e = assertThrows(SourceFailureException.class, () -> assembler(null).assemble("AAPL", "t", null));

        assertEquals("portfolio", e.source());
        assertSame(cause, e.getCause());
    }

    @Test
    void failingCashReaderIsACashSourceFailure() {
        when(portfolio.read()).thenReturn(new Portfolio(List.of(), BigDecimal.TEN, Map.of(), Instant.now()));
        RuntimeException cause = new IllegalStateException("cash file broken");
        when(cash.read()).thenThrow(cause);

        var e = assertThrows(SourceFailureException.class, () -> assembler(null).assemble("AAPL", "t", null));

        assertEquals("cash", e.source());
        assertSame(cause, e.getCause());
    }

    @Test
    void failingMarketDataFeedIsAMarketDataSourceFailure() {
        healthyPortfolioAndCash();
        RuntimeException cause = new RuntimeException("503");
        when(market.snapshot("AAPL")).thenThrow(cause);

        var e = assertThrows(SourceFailureException.class, () -> assembler(market).assemble("AAPL", "t", null));

        assertEquals("market-data", e.source());
        assertSame(cause, e.getCause());
    }

    @Test
    void sourceFailureFromAReaderKeepsItsOwnSource() {
        SourceFailureException original = new SourceFailureException("broker/positions", "timeout");
        when(portfolio.read()).thenThrow(original);

        var e = assertThrows(SourceFailureException.class, () -> assembler(null).assemble("AAPL", "t", null));

        assertSame(original, e);
    }

    @Test
    void snapshotWithoutLastPriceFailsTheContext() {
        healthyPortfolioAndCash();
        when(market.snapshot("AAPL")).thenReturn(new PriceSnapshot("AAPL", null, BigDecimal.ONE, Instant.now()));

        var e = assertThrows(SourceFailureException.class, () -> assembler(market).assemble("AAPL", "t", null));

        assertEquals("market-data", e.source());
    }

    @Test
    void nullSnapshotFailsTheContext() {
        healthyPortfolioAndCash();
        when(market.snapshot("AAPL")).thenReturn(null);

        var e = assertThrows(SourceFailureException.class, () -> assembler(market).assemble("AAPL", "t", null));

        assertEquals("market-data", e.source());
    }

    @Test
    void bestEffortSnapshotIsNullWhenTheFeedThrows() {
        when(market.snapshot("AAPL")).thenThrow(new RuntimeException("circuit open"));

        assertNull(assembler(market).snapshot("AAPL"));
    }

    @Test
    void bestEffortSnapshotIsNullWhenTheFeedIsAbsent() {
        assertNull(assembler(null).snapshot("AAPL"));
    }

    @Test
    void bestEffortSnapshotReturnsTheFeedsAnswer() {
        PriceSnapshot s = new PriceSnapshot("AAPL", BigDecimal.TEN, BigDecimal.ONE, Instant.now());
        when(market.snapshot("AAPL")).thenReturn(s);

        assertSame(s, assembler(market).snapshot("AAPL"));
    }
}
