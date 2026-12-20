package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.persistence.LedgerStore.TradeRecord;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import io.github.signalbot.persistence.TradeQueryStore.OpeningBuy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link PaperWalletImpl} takes every "now" of a fill from the injected {@link Clock}: the trade's
 * {@code filledAt}, a new position's {@code openedAt}, the {@link PaperFill}'s time and, in Almaty time, the day a
 * SELL's realised P&L is booked to (the day the daily loss stop reads). Asia/Almaty is UTC+5, so midnight there
 * is 19:00Z: 18:30Z on 3 December is still 3 December, 19:00Z is 4 December. Same in-memory fakes, real {@link FeeModel} and {@link FxConverter} as
 * {@code PaperWalletZeroBuyTest}.
 */
class PaperWalletClockTest {

    private static final String SYMBOL = "AAPL";
    private static final Instant NOW = Instant.parse("2026-12-03T18:30:00Z");

    private FakePositions positions;
    private FakeLedger ledger;
    private PaperWalletImpl wallet;

    private PaperWalletImpl walletAt(Instant now) {
        return newWallet(Clock.fixed(now, ZoneOffset.UTC));
    }

    @BeforeEach
    void setUp() {
        positions = new FakePositions();
        ledger = new FakeLedger();
        wallet = walletAt(NOW);
    }

    private PaperWalletImpl newWallet(Clock clock) {
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
        PaperWalletProperties props = new PaperWalletProperties(
                new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        return new PaperWalletImpl(null, positions, new FakeCash(), ledger, fx, new FeeModel(fx, props), props,
                new FakeTrades(), clock);
    }

    @Test
    void buyOpeningAPositionStampsItAndTheTradeWithTheClock() {
        PaperFill fill = wallet.applyAt(verdict(Action.BUY, "10"), new BigDecimal("100"));

        assertEquals(NOW, positions.rows.get(SYMBOL).openedAt());
        assertEquals(1, ledger.trades.size());
        assertEquals(NOW, ledger.trades.get(0).filledAt());
        assertEquals(NOW, fill.filledAt());
    }

    @Test
    void buyAddingToAPositionKeepsItsOpenedAtAndStampsTheTradeWithTheClock() {
        Instant opened = Instant.parse("2026-12-01T10:00:00Z");
        positions.rows.put(SYMBOL, new PaperPositionRow(SYMBOL, null, Venue.US, new BigDecimal("10"),
                new BigDecimal("100.000000"), Ccy.USD, opened));

        wallet.applyAt(verdict(Action.BUY, "5"), new BigDecimal("110"));

        assertEquals(opened, positions.rows.get(SYMBOL).openedAt());
        assertEquals(NOW, ledger.trades.get(0).filledAt());
    }

    @Test
    void sellBeforeAlmatyMidnightBooksRealisedPnlToThatDayAndStampsTheTrade() {
        holdTen();

        PaperFill fill = wallet.applyAt(verdict(Action.SELL, "4"), new BigDecimal("90"));

        assertEquals(List.of(LocalDate.of(2026, 12, 3)), ledger.pnlDays);
        assertEquals(NOW, ledger.trades.get(0).filledAt());
        assertEquals(NOW, fill.filledAt());
    }

    @Test
    void sellAtAlmatyMidnightBooksRealisedPnlToTheNextDay() {
        Instant midnightAlmaty = Instant.parse("2026-12-03T19:00:00Z");
        holdTen();

        PaperFill fill = walletAt(midnightAlmaty).applyAt(verdict(Action.SELL, "4"), new BigDecimal("90"));

        assertEquals(List.of(LocalDate.of(2026, 12, 4)), ledger.pnlDays);
        assertEquals(midnightAlmaty, ledger.trades.get(0).filledAt());
        assertEquals(midnightAlmaty, fill.filledAt());
    }

    private void holdTen() {
        positions.rows.put(SYMBOL, new PaperPositionRow(SYMBOL, null, Venue.US, new BigDecimal("10"),
                new BigDecimal("100.000000"), Ccy.USD, Instant.parse("2026-12-01T10:00:00Z")));
    }

    private static Verdict verdict(Action action, String qty) {
        return new Verdict(SYMBOL, action, new BigDecimal(qty), null, null, null, 0.7, "test",
                NOW.plusSeconds(3600));
    }

    private static final class FakePositions extends PositionStore {
        final Map<String, PaperPositionRow> rows = new HashMap<>();

        FakePositions() {
            super(null);
        }

        @Override
        public Optional<PaperPositionRow> find(String secCode) {
            return Optional.ofNullable(rows.get(secCode));
        }

        @Override
        public void upsert(PaperPositionRow row) {
            rows.put(row.secCode(), row);
        }

        @Override
        public void delete(String secCode) {
            rows.remove(secCode);
        }
    }

    private static final class FakeCash extends CashStore {
        FakeCash() {
            super(null);
        }

        @Override
        public void adjust(Ccy currency, BigDecimal delta) {
        }
    }

    private static final class FakeLedger extends LedgerStore {
        final List<TradeRecord> trades = new ArrayList<>();
        final List<LocalDate> pnlDays = new ArrayList<>();

        FakeLedger() {
            super(null);
        }

        @Override
        public long insertTrade(TradeRecord t) {
            trades.add(t);
            return trades.size();
        }

        @Override
        public void accrueTax(long tradeId, BigDecimal realizedGainKzt, BigDecimal taxKzt) {
        }

        @Override
        public void addRealizedPnl(LocalDate date, BigDecimal realizedKzt) {
            pnlDays.add(date);
        }
    }

    private static final class FakeTrades extends TradeQueryStore {
        FakeTrades() {
            super(null);
        }

        @Override
        public List<OpeningBuy> openingBuys(String symbol, Instant openedAt) {
            return List.of();
        }

        @Override
        public int setResultR(long executionId, BigDecimal resultR) {
            return 0;
        }
    }
}
