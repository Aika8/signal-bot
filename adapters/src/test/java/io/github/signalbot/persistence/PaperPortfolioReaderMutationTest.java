package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.MarketDataFeed;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.CashStore.CashRow;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests that kill the mutants of {@link PaperPortfolioReader} the older tests let through (SB-707,
 * {@code docs/backlog/reports/SB-707.md}): failure reporting, rounding of each figure, the fields copied into
 * {@link Position}, the FX map and the timestamp.
 */
class PaperPortfolioReaderMutationTest {

    private static final Map<Ccy, BigDecimal> RATES = Map.of(
            Ccy.KZT, BigDecimal.ONE,
            Ccy.USD, BigDecimal.ONE,
            Ccy.EUR, new BigDecimal("550.5"));

    private static final Instant OPENED = Instant.parse("2026-12-01T10:00:00Z");

    private final PositionStore positions = mock(PositionStore.class);
    private final CashStore cash = mock(CashStore.class);
    private final FxConverter fx = mock(FxConverter.class);
    private final MarketDataFeed feed = mock(MarketDataFeed.class);

    @BeforeEach
    void stubs() {
        when(fx.toKzt(any(), any())).thenAnswer(i ->
                ((BigDecimal) i.getArgument(0)).multiply(RATES.get((Ccy) i.getArgument(1))));
        when(fx.rateOf(any())).thenAnswer(i -> RATES.get((Ccy) i.getArgument(0)));
        when(positions.findAll()).thenReturn(List.of());
        when(cash.findAll()).thenReturn(List.of());
    }

    @SuppressWarnings("unchecked")
    private PaperPortfolioReader reader() {
        ObjectProvider<MarketDataFeed> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(feed);
        return new PaperPortfolioReader(positions, cash, fx, p);
    }

    private void holding(String sec, String qty, String avg) {
        when(positions.findAll()).thenReturn(List.of(new PaperPositionRow(sec, null, Venue.US,
                new BigDecimal(qty), new BigDecimal(avg), Ccy.USD, OPENED)));
    }

    private void last(String sec, String price) {
        when(feed.snapshot(sec)).thenReturn(
                new PriceSnapshot(sec, new BigDecimal(price), new BigDecimal(price), Instant.now()));
    }

    @Test
    void nullSnapshotFailsAsMarketDataNamingTheSymbol() {
        holding("AAPL", "1", "100");
        when(feed.snapshot("AAPL")).thenReturn(null);

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> reader().read());

        assertEquals("market-data", e.source());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
    }

    @Test
    void missingLastPriceFailsAsMarketDataNamingTheSymbol() {
        holding("AAPL", "1", "100");
        when(feed.snapshot("AAPL")).thenReturn(new PriceSnapshot("AAPL", null, null, Instant.now()));

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> reader().read());

        assertEquals("market-data", e.source());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
    }

    @Test
    void snapshotErrorKeepsSourceSymbolReasonAndCause() {
        holding("AAPL", "1", "100");
        RuntimeException cause = new RuntimeException("circuit open");
        when(feed.snapshot("AAPL")).thenThrow(cause);

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> reader().read());

        assertEquals("market-data", e.source());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
        assertTrue(e.getMessage().contains("circuit open"), e.getMessage());
        assertSame(cause, e.getCause());
    }

    @Test
    void marketValueRoundsHalfUpToFourDecimals() {
        holding("AAPL", "5", "1");
        last("AAPL", "1.00005"); // 5 * 1.00005 = 5.00025: HALF_UP 5.0003, HALF_EVEN and DOWN 5.0002

        assertEquals(new BigDecimal("5.0003"), reader().read().positions().get(0).marketValueKzt());
    }

    @Test
    void pnlPercentIsOnTheEntryPriceRoundedHalfUpToSixDecimals() {
        holding("AAPL", "1", "8");
        last("AAPL", "8.0005"); // 0.0005 / 8 = 0.0000625: HALF_UP 0.000063, HALF_EVEN and DOWN 0.000062

        assertEquals(new BigDecimal("0.000063"), reader().read().positions().get(0).unrealizedPnlPct());
    }

    @Test
    void totalRoundsHalfUpToFourDecimals() {
        when(cash.findAll()).thenReturn(List.of(
                new CashRow(Ccy.KZT, new BigDecimal("0.00025"), BigDecimal.ZERO)));

        assertEquals(new BigDecimal("0.0003"), reader().read().totalValueKzt());
    }

    @Test
    void positionCopiesTheRowAndHasNoOrdersAttached() {
        when(positions.findAll()).thenReturn(List.of(new PaperPositionRow("KZTO", "XX0000000001", Venue.KASE,
                new BigDecimal("7"), new BigDecimal("100"), Ccy.USD, OPENED)));
        last("KZTO", "100");

        Position position = reader().read().positions().get(0);

        assertEquals("KZTO", position.secCode());
        assertEquals("XX0000000001", position.isin());
        assertEquals(Venue.KASE, position.venue());
        assertEquals(new BigDecimal("7"), position.quantity());
        assertEquals(new BigDecimal("7"), position.available());
        assertEquals(OPENED, position.openedAt());
        assertFalse(position.hasTakeProfit());
        assertFalse(position.hasStopLoss());
    }

    @Test
    void fxRatesAreOneForKztAndTheConverterRatesOtherwise() {
        Map<Ccy, BigDecimal> rates = Map.of(
                Ccy.KZT, new BigDecimal("2"), Ccy.USD, new BigDecimal("500"), Ccy.EUR, new BigDecimal("550.5"));
        doAnswer(i -> rates.get((Ccy) i.getArgument(0))).when(fx).rateOf(any());

        Map<Ccy, BigDecimal> fxRates = reader().read().fxRates();

        assertEquals(BigDecimal.ONE, fxRates.get(Ccy.KZT));
        assertEquals(new BigDecimal("500"), fxRates.get(Ccy.USD));
        assertEquals(new BigDecimal("550.5"), fxRates.get(Ccy.EUR));
    }

    @Test
    void asOfIsTheTimeOfTheRead() {
        Instant before = Instant.now();
        Portfolio portfolio = reader().read();
        Instant after = Instant.now();

        assertFalse(portfolio.asOf().isBefore(before));
        assertFalse(portfolio.asOf().isAfter(after));
    }
}
