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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A message-less source failure never reads as "<source>: null" (AUTO-20261209-28). */
class ContextAssemblerNullCauseTest {

    private final PortfolioReader portfolio = mock(PortfolioReader.class);
    private final CashReader cash = mock(CashReader.class);
    private final MarketDataFeed market = mock(MarketDataFeed.class);
    private final NewsFeed news = mock(NewsFeed.class);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    private ContextAssembler assembler() {
        when(portfolio.read()).thenReturn(new Portfolio(List.of(), BigDecimal.TEN, Map.of(), Instant.now()));
        when(cash.read()).thenReturn(List.of());
        return new ContextAssembler(portfolio, cash, provider(market), provider(news));
    }

    @Test
    void messageLessSnapshotFailureIsNamedByItsClass() {
        when(market.snapshot("AAPL")).thenThrow(new NullPointerException());
        var e = assertThrows(SourceFailureException.class, () -> assembler().assemble("AAPL", "t", null));
        assertEquals("market-data", e.source());
        assertEquals("market-data: NullPointerException", e.getMessage());
    }

    @Test
    void messageLessNewsFailureIsNamedByItsClass() {
        when(market.snapshot("AAPL")).thenReturn(
                new PriceSnapshot("AAPL", BigDecimal.ONE, BigDecimal.ONE, Instant.now()));
        when(news.newsSince(any(), any())).thenThrow(new NullPointerException());
        var e = assertThrows(SourceFailureException.class, () -> assembler().assemble("AAPL", "t", null));
        assertEquals("news", e.source());
        assertEquals("news: NullPointerException", e.getMessage());
    }

    @Test
    void causeWithMessageKeepsTodaysText() {
        when(market.snapshot("AAPL")).thenThrow(new RuntimeException("circuit open"));
        var e = assertThrows(SourceFailureException.class, () -> assembler().assemble("AAPL", "t", null));
        assertEquals("market-data: circuit open", e.getMessage());
    }
}
