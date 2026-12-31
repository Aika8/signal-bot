package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.FxSourceProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.MarketDataFeed;
import io.github.signalbot.fx.FxRateSource;
import io.github.signalbot.fx.FxSnapshot;
import io.github.signalbot.persistence.CashStore.CashRow;
import io.github.signalbot.persistence.LedgerStore.TradeRecord;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * One booking and one valuation use one reading of the rate (D-016), and only a BUY refuses a stale one. The source
 * below changes its rate at every question, so any amount taken from a second reading would not add up.
 */
class PaperWalletFxSnapshotTest {

    private static final Instant NOW = Instant.parse("2026-12-28T13:00:00Z");
    private static final LocalDate OLD = LocalDate.of(2026, 11, 28);

    /** 450, then 451, 452, …: a new rate at each reading. */
    private static final class MovingRate implements FxRateSource {
        private int reads;
        private String stale;

        @Override
        public FxSnapshot current() {
            BigDecimal usd = BigDecimal.valueOf(450 + reads++);
            return new FxSnapshot(usd, usd.add(BigDecimal.TEN), OLD, FxSnapshot.NBK);
        }

        @Override
        public Optional<String> staleReason() {
            return Optional.ofNullable(stale);
        }
    }

    private final MovingRate rate = new MovingRate();
    private final PositionStore positions = mock(PositionStore.class);
    private final CashStore cash = mock(CashStore.class);
    private final LedgerStore ledger = mock(LedgerStore.class);
    private final PaperWalletProperties props = new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.15"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);

    private static FxConverter nbk(FxRateSource source) {
        return new FxConverter(new FxProperties(new BigDecimal("525"), new BigDecimal("565")),
                new FxSourceProperties(FxSourceProperties.Source.NBK, 5, "http://unused.test"), provider(source));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private PaperWalletImpl wallet(FxConverter fx) {
        return new PaperWalletImpl(null, positions, cash, ledger, fx, new FeeModel(fx, props), props,
                mock(TradeQueryStore.class), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void holding(String quantity) {
        when(positions.find("AAPL")).thenReturn(Optional.of(new PaperPositionRow("AAPL", null, Venue.US,
                new BigDecimal(quantity), new BigDecimal("100"), Ccy.USD, NOW.minusSeconds(86400 * 40L))));
    }

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, BigDecimal.TEN, null, null, null, 0.7, "test", NOW.plusSeconds(600));
    }

    private TradeRecord booked() {
        ArgumentCaptor<TradeRecord> trade = ArgumentCaptor.forClass(TradeRecord.class);
        verify(ledger).insertTrade(trade.capture());
        return trade.getValue();
    }

    private static void amount(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + ", was " + actual);
    }

    @Test
    void aSellOnAThirtyDayOldRateIsBookedWithOneReading() {
        rate.stale = "FX rate is stale";
        holding("10");

        PaperFill fill = wallet(nbk(rate)).applyAt(verdict(Action.SELL), new BigDecimal("120"));

        TradeRecord trade = booked();
        amount("450", trade.fxRate());
        assertEquals(OLD, trade.fxDate());
        assertEquals("NBK", trade.fxSource());
        amount("540000", trade.notionalKzt());       // 120 × 10 × 450
        amount("1125", trade.feeKzt());              // (0.15 × 10 + 1.00) × 450
        amount("90000", trade.realizedGainKzt());    // (120 − 100) × 10 × 450
        amount("9000", trade.taxKzt());
        amount("1125", fill.feeBreakdown().totalKzt());
        verify(cash).adjust(Ccy.KZT, new BigDecimal("538875.0000"));
    }

    @Test
    void aBuyOnAFreshRateIsBookedWithOneReading() {
        when(positions.find("AAPL")).thenReturn(Optional.empty());

        wallet(nbk(rate)).applyAt(verdict(Action.BUY), new BigDecimal("100"));

        TradeRecord trade = booked();
        amount("450", trade.fxRate());
        amount("450000", trade.notionalKzt());
        amount("1125", trade.feeKzt());
    }

    @Test
    void aBuyConfirmedAfterTheRateBecameStaleBooksNothing() {
        rate.stale = "FX rate is stale: the last NBK rate is for 2026-11-28";
        when(positions.find("AAPL")).thenReturn(Optional.empty());

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> wallet(nbk(rate)).applyAt(verdict(Action.BUY), new BigDecimal("100")));

        assertEquals(rate.stale, e.getMessage());
        verifyNoInteractions(cash, ledger);
    }

    @Test
    void aFixedRateIsStoredWithoutADate() {
        when(positions.find("AAPL")).thenReturn(Optional.empty());
        FxConverter fixed = new FxConverter(new FxProperties(new BigDecimal("525"), new BigDecimal("565")));

        wallet(fixed).applyAt(verdict(Action.BUY), new BigDecimal("100"));

        TradeRecord trade = booked();
        amount("525", trade.fxRate());
        assertNull(trade.fxDate());
        assertEquals("FIXED", trade.fxSource());
    }

    @Test
    void aValuationUsesOneReadingForPositionsCashAndTheShownRate() {
        when(positions.findAll()).thenReturn(List.of(new PaperPositionRow("AAPL", null, Venue.US, BigDecimal.TEN,
                new BigDecimal("100"), Ccy.USD, NOW)));
        when(cash.findAll()).thenReturn(List.of(new CashRow(Ccy.USD, BigDecimal.TEN, BigDecimal.ZERO),
                new CashRow(Ccy.EUR, BigDecimal.TEN, BigDecimal.ZERO)));
        MarketDataFeed feed = mock(MarketDataFeed.class);
        when(feed.snapshot(any())).thenReturn(
                new PriceSnapshot("AAPL", new BigDecimal("100"), new BigDecimal("100"), NOW));

        Portfolio portfolio = new PaperPortfolioReader(positions, cash, nbk(rate), provider(feed)).read();

        amount("459100", portfolio.totalValueKzt()); // 1000 × 450 + 10 × 450 + 10 × 460
        amount("450", portfolio.fxRates().get(Ccy.USD));
        assertEquals("NBK", portfolio.fxOrigin().source());
        assertEquals(OLD, portfolio.fxOrigin().date());
    }
}
