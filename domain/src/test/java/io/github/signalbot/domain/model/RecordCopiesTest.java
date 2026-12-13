package io.github.signalbot.domain.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The records of the decision input keep their own copies of the collections they are given. */
class RecordCopiesTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private static Position position(String secCode) {
        return new Position(secCode, null, null, new BigDecimal("1"), new BigDecimal("1"), null, null,
                Ccy.USD, null, null, null, false, false, NOW);
    }

    private static CashBalance cash(Ccy ccy) {
        return new CashBalance(ccy, new BigDecimal("100"), new BigDecimal("100"), BigDecimal.ZERO);
    }

    private static NewsItem news(String headline) {
        return new NewsItem("AAPL", headline, "fixture", NOW, "https://example.invalid/" + headline);
    }

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, BigDecimal.ONE, null, null, null, 0.5, "fixture", NOW);
    }

    private static DecisionContext context(List<CashBalance> cash, List<NewsItem> news) {
        return new DecisionContext("AAPL", "price move", null, cash, news, null, null, true);
    }

    @Test
    void portfolioDoesNotFollowLaterChangesOfThePassedListAndMap() {
        List<Position> positions = new ArrayList<>(List.of(position("AAPL")));
        Map<Ccy, BigDecimal> fx = new HashMap<>(Map.of(Ccy.USD, new BigDecimal("500")));
        Portfolio portfolio = new Portfolio(positions, new BigDecimal("1000"), fx, NOW);

        positions.add(position("MSFT"));
        positions.clear();
        fx.put(Ccy.EUR, new BigDecimal("550"));
        fx.remove(Ccy.USD);

        assertEquals(List.of(position("AAPL")), portfolio.positions());
        assertEquals(Map.of(Ccy.USD, new BigDecimal("500")), portfolio.fxRates());
    }

    @Test
    void portfolioTurnsNullCollectionsIntoEmptyOnes() {
        Portfolio portfolio = new Portfolio(null, BigDecimal.ZERO, null, NOW);

        assertTrue(portfolio.positions().isEmpty());
        assertTrue(portfolio.fxRates().isEmpty());
    }

    @Test
    void portfolioCollectionsAreUnmodifiable() {
        Portfolio portfolio = new Portfolio(new ArrayList<>(List.of(position("AAPL"))), BigDecimal.ZERO,
                new HashMap<>(Map.of(Ccy.USD, new BigDecimal("500"))), NOW);

        assertThrows(UnsupportedOperationException.class, () -> portfolio.positions().add(position("MSFT")));
        assertThrows(UnsupportedOperationException.class, () -> portfolio.positions().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> portfolio.fxRates().put(Ccy.EUR, new BigDecimal("550")));
        assertThrows(UnsupportedOperationException.class, () -> portfolio.fxRates().clear());
    }

    @Test
    void decisionContextDoesNotFollowLaterChangesOfThePassedLists() {
        List<CashBalance> cash = new ArrayList<>(List.of(cash(Ccy.KZT)));
        List<NewsItem> news = new ArrayList<>(List.of(news("first")));
        DecisionContext ctx = context(cash, news);

        cash.add(cash(Ccy.USD));
        news.clear();

        assertEquals(List.of(cash(Ccy.KZT)), ctx.cash());
        assertEquals(List.of(news("first")), ctx.news());
    }

    @Test
    void decisionContextWithAtrAlsoCopiesItsLists() {
        List<CashBalance> cash = new ArrayList<>(List.of(cash(Ccy.KZT)));
        List<NewsItem> news = new ArrayList<>();
        DecisionContext ctx = new DecisionContext("AAPL", "news", null, cash, news, null, null, true,
                new BigDecimal("2.5"));

        cash.clear();
        news.add(news("late"));

        assertEquals(List.of(cash(Ccy.KZT)), ctx.cash());
        assertTrue(ctx.news().isEmpty());
    }

    @Test
    void decisionContextTurnsNullListsIntoEmptyOnes() {
        DecisionContext ctx = context(null, null);

        assertTrue(ctx.cash().isEmpty());
        assertTrue(ctx.news().isEmpty());
    }

    @Test
    void decisionContextListsAreUnmodifiable() {
        DecisionContext ctx = context(new ArrayList<>(List.of(cash(Ccy.KZT))),
                new ArrayList<>(List.of(news("first"))));

        assertThrows(UnsupportedOperationException.class, () -> ctx.cash().add(cash(Ccy.USD)));
        assertThrows(UnsupportedOperationException.class, () -> ctx.cash().clear());
        assertThrows(UnsupportedOperationException.class, () -> ctx.news().add(news("second")));
        assertThrows(UnsupportedOperationException.class, () -> ctx.news().clear());
    }

    @Test
    void verdictIsATradeOnlyForBuyAndSell() {
        assertTrue(verdict(Action.BUY).isTrade());
        assertTrue(verdict(Action.SELL).isTrade());
        assertFalse(verdict(Action.HOLD).isTrade());
        assertFalse(verdict(null).isTrade());
    }
}
