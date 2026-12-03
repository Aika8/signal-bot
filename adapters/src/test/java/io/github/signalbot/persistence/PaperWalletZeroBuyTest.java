package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.persistence.LedgerStore.TradeRecord;
import io.github.signalbot.persistence.PositionStore.PaperPositionRow;
import io.github.signalbot.persistence.TradeQueryStore.OpeningBuy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
 * A BUY of quantity 0 is refused by {@link PaperWalletImpl#applyAt} before anything is booked: no cash moves (no
 * per-order fee), no position is created or touched, no trade is written. Same in-memory fakes, real
 * {@link FeeModel} and {@link FxConverter} as {@code PaperWalletAverageTest}.
 */
class PaperWalletZeroBuyTest {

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

    @Test
    void buyOfZeroWithNoPositionIsRefusedAndBooksNothing() {
        assertThrows(IllegalArgumentException.class,
                () -> wallet.applyAt(buy("0"), new BigDecimal("100")));

        assertNothingBooked();
        assertTrue(positions.rows.isEmpty(), "no 0-quantity position may be created");
    }

    @Test
    void buyOfZeroOnAHeldPositionIsRefusedAndLeavesItUnchanged() {
        PaperPositionRow held = new PaperPositionRow(SYMBOL, null, Venue.US, new BigDecimal("10"),
                new BigDecimal("100.000000"), Ccy.USD, Instant.parse("2026-12-01T10:00:00Z"));
        positions.rows.put(SYMBOL, held);

        assertThrows(IllegalArgumentException.class,
                () -> wallet.applyAt(buy("0"), new BigDecimal("120"), 7L));

        assertNothingBooked();
        assertEquals(held, positions.rows.get(SYMBOL));
    }

    @Test
    void buyOfZeroAtAnotherScaleIsAlsoRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> wallet.applyAt(buy("0.000"), new BigDecimal("100")));

        assertNothingBooked();
    }

    private void assertNothingBooked() {
        assertEquals(0, cash.adjustCalls, "cash.adjust must not be called");
        assertEquals(0, positions.upsertCalls, "positions.upsert must not be called");
        assertTrue(ledger.trades.isEmpty(), "ledger.insertTrade must not be called");
    }

    private static Verdict buy(String qty) {
        return new Verdict(SYMBOL, Action.BUY, new BigDecimal(qty), null, null, null, 0.7, "test",
                Instant.now().plusSeconds(3600));
    }

    private static final class FakePositions extends PositionStore {
        final Map<String, PaperPositionRow> rows = new HashMap<>();
        int upsertCalls;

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
            throw new AssertionError("a BUY never deletes a position");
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
            throw new AssertionError("a BUY accrues no tax");
        }

        @Override
        public void addRealizedPnl(LocalDate date, BigDecimal realizedKzt) {
            throw new AssertionError("a BUY realises no P&L");
        }
    }

    private static final class FakeTrades extends TradeQueryStore {
        FakeTrades() {
            super(null);
        }

        @Override
        public List<OpeningBuy> openingBuys(String symbol, Instant openedAt) {
            throw new AssertionError("a BUY looks up no opening buys");
        }

        @Override
        public int setResultR(long executionId, BigDecimal resultR) {
            throw new AssertionError("a BUY sets no result R");
        }
    }
}
