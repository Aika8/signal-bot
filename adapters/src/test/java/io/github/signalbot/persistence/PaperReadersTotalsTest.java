package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.MarketDataFeed;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Totals across currencies for the paper readers: EUR and USD cash, and the zero-entry P&L guard. */
class PaperReadersTotalsTest {

    private static final Map<Ccy, BigDecimal> RATES = Map.of(
            Ccy.KZT, BigDecimal.ONE,
            Ccy.USD, new BigDecimal("500"),
            Ccy.EUR, new BigDecimal("550.5"));

    private final PositionStore positions = mock(PositionStore.class);
    private final CashStore cash = mock(CashStore.class);
    private final FxConverter fx = mock(FxConverter.class);
    private final MarketDataFeed feed = mock(MarketDataFeed.class);

    @BeforeEach
    void rates() {
        when(fx.toKzt(any(), any())).thenAnswer(i ->
                ((BigDecimal) i.getArgument(0)).multiply(RATES.get((Ccy) i.getArgument(1))));
        when(fx.rateOf(any())).thenAnswer(i -> RATES.get((Ccy) i.getArgument(0)));
    }

    @SuppressWarnings("unchecked")
    private PaperPortfolioReader portfolioReader() {
        ObjectProvider<MarketDataFeed> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(feed);
        return new PaperPortfolioReader(positions, cash, fx, p);
    }

    private static PaperPositionRow row(String sec, String qty, String avg, Ccy ccy) {
        return new PaperPositionRow(sec, null, Venue.US, new BigDecimal(qty), new BigDecimal(avg), ccy,
                Instant.parse("2026-12-01T10:00:00Z"));
    }

    private void last(String sec, String price) {
        when(feed.snapshot(sec)).thenReturn(
                new PriceSnapshot(sec, new BigDecimal(price), new BigDecimal(price), Instant.now()));
    }

    @Test
    void totalIsPositionsPlusUsdEurAndKztCashInKztAtScale4() {
        when(positions.findAll()).thenReturn(List.of(
                row("AAPL", "2", "100", Ccy.USD),
                row("SAP", "3", "200", Ccy.EUR)));
        last("AAPL", "110.25");
        last("SAP", "190");
        when(cash.findAll()).thenReturn(List.of(
                new CashRow(Ccy.USD, new BigDecimal("10.5"), BigDecimal.ZERO),
                new CashRow(Ccy.EUR, new BigDecimal("20.01"), BigDecimal.ZERO),
                new CashRow(Ccy.KZT, new BigDecimal("1000"), BigDecimal.ZERO)));

        Portfolio portfolio = portfolioReader().read();

        // positions: 2 * 110.25 * 500 = 110250; 3 * 190 * 550.5 = 313785
        // cash: 10.5 * 500 = 5250; 20.01 * 550.5 = 11015.505; 1000
        BigDecimal expected = new BigDecimal("441300.5050");
        assertEquals(expected, portfolio.totalValueKzt());
        assertEquals(4, portfolio.totalValueKzt().scale());
        assertEquals(new BigDecimal("110250.0000"), portfolio.positions().get(0).marketValueKzt());
        assertEquals(new BigDecimal("313785.0000"), portfolio.positions().get(1).marketValueKzt());
        assertEquals(0, portfolio.fxRates().get(Ccy.EUR).compareTo(new BigDecimal("550.5")));
    }

    @Test
    void cashOnlyEurAndUsdTotal() {
        when(positions.findAll()).thenReturn(List.of());
        when(cash.findAll()).thenReturn(List.of(
                new CashRow(Ccy.USD, new BigDecimal("1.23456"), BigDecimal.ZERO),
                new CashRow(Ccy.EUR, new BigDecimal("2"), BigDecimal.ZERO)));

        // 1.23456 * 500 = 617.28; 2 * 550.5 = 1101
        assertEquals(new BigDecimal("1718.2800"), portfolioReader().read().totalValueKzt());
    }

    @Test
    void zeroAverageEntryGivesZeroPnlPercent() {
        when(positions.findAll()).thenReturn(List.of(row("GIFT", "5", "0", Ccy.USD)));
        last("GIFT", "12");
        when(cash.findAll()).thenReturn(List.of());

        var position = portfolioReader().read().positions().get(0);

        assertEquals(0, position.unrealizedPnlPct().compareTo(BigDecimal.ZERO));
        assertEquals(0, position.unrealizedPnl().compareTo(new BigDecimal("60")));
    }

    @Test
    void cashReaderConvertsEachCurrencyOnceAtScale4() {
        when(cash.findAll()).thenReturn(List.of(
                new CashRow(Ccy.USD, new BigDecimal("10.12345"), new BigDecimal("1")),
                new CashRow(Ccy.EUR, new BigDecimal("3"), BigDecimal.ZERO),
                new CashRow(Ccy.KZT, new BigDecimal("700"), BigDecimal.ZERO)));

        List<CashBalance> balances = new PaperCashReader(cash, fx).read();

        assertEquals(3, balances.size());
        // 10.12345 * 500 = 5061.725 -> 5061.7250
        assertEquals(new CashBalance(Ccy.USD, new BigDecimal("10.12345"), new BigDecimal("5061.7250"),
                new BigDecimal("1")), balances.get(0));
        assertEquals(new BigDecimal("1651.5000"), balances.get(1).balanceKzt());
        assertEquals(Ccy.EUR, balances.get(1).currency());
        assertEquals(new BigDecimal("700.0000"), balances.get(2).balanceKzt());
        verify(fx, times(1)).toKzt(any(), eq(Ccy.USD));
        verify(fx, times(1)).toKzt(any(), eq(Ccy.EUR));
        verify(fx, times(1)).toKzt(any(), eq(Ccy.KZT));
    }
}
