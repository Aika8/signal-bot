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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A fill at a price of zero, below zero or {@code null} is refused by {@link PaperWalletImpl#applyAt} before anything
 * is booked: no cash moves, no position is created, changed or deleted, no trade and no realised P&L is written. A
 * fill at 0.01 is booked as before. Same in-memory fakes, real {@link FeeModel} and {@link FxConverter} as
 * {@code PaperWalletZeroBuyTest}.
 */
class PaperWalletNonPositivePriceTest {

    private static final String SYMBOL = "AAPL";

    private FakePositions positions;
    private FakeCash cash;
    private FakeLedger ledger;
    private PaperWalletImpl wallet;

    @BeforeEach
    void setUp() {
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
        PaperWalletProperties props = new PaperWalletProperties(
                new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        positions = new FakePositions();
        cash = new FakeCash();
        ledger = new FakeLedger();
        wallet = new PaperWalletImpl(null, positions, cash, ledger, fx, new FeeModel(fx, props), props,
                new FakeTrades());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "0.00", "-1"})
    void buyAtNonPositivePriceIsRefusedAndBooksNothing(String price) {
        BigDecimal fillPrice = price == null ? null : new BigDecimal(price);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> wallet.applyAt(verdict(Action.BUY, "5"), fillPrice));

        assertMessageNames(e, fillPrice, Action.BUY);
        assertNothingBooked();
        assertTrue(positions.rows.isEmpty(), "no position may be created");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0", "0.00", "-1"})
    void sellAtNonPositivePriceIsRefusedAndLeavesThePositionUnchanged(String price) {
        BigDecimal fillPrice = price == null ? null : new BigDecimal(price);
        PaperPositionRow held = heldPosition();
        positions.rows.put(SYMBOL, held);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> wallet.applyAt(verdict(Action.SELL, "10"), fillPrice, 7L));

        assertMessageNames(e, fillPrice, Action.SELL);
        assertNothingBooked();
        assertEquals(held, positions.rows.get(SYMBOL));
    }

    @Test
    void buyAtOneCentIsBookedAsBefore() {
        PaperFill fill = wallet.applyAt(verdict(Action.BUY, "5"), new BigDecimal("0.01"));

        assertEquals(0, new BigDecimal("0.01").compareTo(fill.fillPrice()));
        assertEquals(1, cash.adjustCalls);
        assertEquals(1, positions.upsertCalls);
        assertEquals(1, ledger.trades.size());
        assertEquals(0, new BigDecimal("0.01").compareTo(ledger.trades.get(0).fillPrice()));
    }

    @Test
    void sellAtOneCentIsBookedAsBefore() {
        positions.rows.put(SYMBOL, heldPosition());

        PaperFill fill = wallet.applyAt(verdict(Action.SELL, "10"), new BigDecimal("0.01"));

        assertEquals(0, new BigDecimal("0.01").compareTo(fill.fillPrice()));
        assertEquals(1, cash.adjustCalls);
        assertEquals(1, positions.deleteCalls);
        assertEquals(1, ledger.trades.size());
        assertEquals(1, ledger.realizedPnlCalls);
    }

    private void assertMessageNames(IllegalArgumentException e, BigDecimal price, Action action) {
        String msg = e.getMessage();
        assertTrue(msg.contains(String.valueOf(price)), "message must name the price: " + msg);
        assertTrue(msg.contains(action.name()), "message must name the action: " + msg);
        assertTrue(msg.contains(SYMBOL), "message must name the symbol: " + msg);
    }

    private void assertNothingBooked() {
        assertEquals(0, cash.adjustCalls, "cash.adjust must not be called");
        assertEquals(0, positions.upsertCalls, "positions.upsert must not be called");
        assertEquals(0, positions.deleteCalls, "positions.delete must not be called");
        assertTrue(ledger.trades.isEmpty(), "ledger.insertTrade must not be called");
        assertEquals(0, ledger.realizedPnlCalls, "ledger.addRealizedPnl must not be called");
    }

    private static PaperPositionRow heldPosition() {
        return new PaperPositionRow(SYMBOL, null, Venue.US, new BigDecimal("10"),
                new BigDecimal("100.000000"), Ccy.USD, Instant.parse("2026-12-01T10:00:00Z"));
    }

    private static Verdict verdict(Action action, String qty) {
        return new Verdict(SYMBOL, action, new BigDecimal(qty), null, null, null, 0.7, "test",
                Instant.now().plusSeconds(3600));
    }

    private static final class FakePositions extends PositionStore {
        final Map<String, PaperPositionRow> rows = new HashMap<>();
        int upsertCalls;
        int deleteCalls;

        FakePositions() {
            super(null);
        }

        @Override
        public Optional<PaperPositionRow> find(String secCode) {
            return Optional.ofNullable(rows.get(secCode));
        }

        @Override
        public void upsert(PaperPositionRow row) {
            upsertCalls++;
            rows.put(row.secCode(), row);
        }

        @Override
        public void delete(String secCode) {
            deleteCalls++;
            rows.remove(secCode);
        }
    }

    private static final class FakeCash extends CashStore {
        int adjustCalls;

        FakeCash() {
            super(null);
        }

        @Override
        public void adjust(Ccy currency, BigDecimal delta) {
            adjustCalls++;
        }
    }

    private static final class FakeLedger extends LedgerStore {
        final List<TradeRecord> trades = new ArrayList<>();
        int realizedPnlCalls;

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
            realizedPnlCalls++;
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
            throw new AssertionError("no result R without opening buys");
        }
    }
}
