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
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The limits of a paper SELL in {@link PaperWalletImpl}: D-003 "SELL: size = Claude quantity capped at the held
 * quantity", a SELL with nothing held, and a HOLD. No database: the stores are in-memory fakes built with a
 * {@code null} client that record every write. FX is fixed at 500 KZT/USD; fees come from {@link FeeModel} with the
 * {@code application.yml} values.
 */
class PaperWalletSellLimitsTest {

    private static final String SYMBOL = "AAPL";
    private static final Instant OPENED_AT = Instant.parse("2026-11-20T15:00:00Z");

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
    void sellOfMoreThanHeldSellsOnlyTheHeldQuantityAndDeletesThePosition() {
        hold("20", "100");

        PaperFill fill = wallet.applyAt(verdict(Action.SELL, "50"), new BigDecimal("110"));

        // capped at the held 20, not the requested 50
        assertEquals(0, new BigDecimal("20").compareTo(fill.quantity()));
        assertEquals(List.of(SYMBOL), positions.deleted);
        assertTrue(positions.rows.isEmpty(), "the position must be gone");
        assertTrue(positions.upserts.isEmpty(), "a full sell must not write a remaining row");

        assertEquals(1, ledger.trades.size());
        TradeRecord sell = ledger.trades.get(0);
        assertEquals(Action.SELL, sell.action());
        assertEquals(0, new BigDecimal("20").compareTo(sell.quantity()));
        // notional: 110 * 20 * 500 = 1100000 -> 1100000.0000 (KZT scale 4)
        assertEquals(new BigDecimal("1100000.0000"), sell.notionalKzt());
        // realised: (110 - 100) * 20 * 500 = 100000 -> 100000.0000; never computed on the requested 50 (250000)
        assertEquals(new BigDecimal("100000.0000"), fill.realizedGain());
        assertEquals(new BigDecimal("100000.0000"), sell.realizedGainKzt());
        // tax: 100000.0000 * 0.10 = 10000.0000
        assertEquals(new BigDecimal("10000.0000"), sell.taxKzt());

        // cash receives the capped proceeds less the fee, in one adjustment
        assertEquals(1, cash.adjustments.size());
        assertEquals(0, new BigDecimal("1100000.0000").subtract(fill.feeBreakdown().totalKzt())
                .compareTo(cash.adjustments.get(0)));
    }

    @Test
    void sellWithNoPositionThrowsAndWritesNothing() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> wallet.applyAt(verdict(Action.SELL, "10"), new BigDecimal("110")));

        assertTrue(e.getMessage().contains(SYMBOL), e.getMessage());
        assertNothingWritten();
        assertTrue(positions.rows.isEmpty());
    }

    @Test
    void sellOfAnotherSymbolDoesNotTouchTheHeldPosition() {
        hold("20", "100");
        PaperPositionRow before = positions.rows.get(SYMBOL);

        assertThrows(IllegalStateException.class,
                () -> wallet.applyAt(new Verdict("MSFT", Action.SELL, new BigDecimal("5"), null, null, null, 0.7,
                        "test", Instant.now().plusSeconds(3600)), new BigDecimal("400")));

        assertNothingWritten();
        assertEquals(before, positions.rows.get(SYMBOL));
    }

    @Test
    void holdThrowsIllegalArgumentAndWritesNothing() {
        assertThrows(IllegalArgumentException.class,
                () -> wallet.applyAt(verdict(Action.HOLD, "0"), new BigDecimal("110")));

        assertNothingWritten();
        assertTrue(positions.rows.isEmpty());
    }

    @Test
    void holdWithAPositionHeldLeavesItUnchanged() {
        hold("20", "100");
        PaperPositionRow before = positions.rows.get(SYMBOL);

        assertThrows(IllegalArgumentException.class,
                () -> wallet.applyAt(verdict(Action.HOLD, "20"), new BigDecimal("110")));

        assertNothingWritten();
        assertEquals(before, positions.rows.get(SYMBOL));
    }

    private void assertNothingWritten() {
        assertTrue(cash.adjustments.isEmpty(), "no cash adjust");
        assertTrue(positions.upserts.isEmpty(), "no position upsert");
        assertTrue(positions.deleted.isEmpty(), "no position delete");
        assertTrue(ledger.trades.isEmpty(), "no insertTrade");
        assertTrue(ledger.taxGains.isEmpty(), "no tax accrual");
        assertFalse(ledger.pnlWritten, "no realised P&L");
    }

    /** Seeds a held position directly, so the fakes' write logs start empty. */
    private void hold(String qty, String avg) {
        positions.rows.put(SYMBOL, new PaperPositionRow(SYMBOL, null, Venue.US, new BigDecimal(qty),
                new BigDecimal(avg), Ccy.USD, OPENED_AT));
    }

    private static Verdict verdict(Action action, String qty) {
        return new Verdict(SYMBOL, action, new BigDecimal(qty), null, null, null, 0.7, "test",
                Instant.now().plusSeconds(3600));
    }

    /** In-memory {@link PositionStore}: one row per symbol, writes recorded. */
    private static final class FakePositions extends PositionStore {
        final Map<String, PaperPositionRow> rows = new HashMap<>();
        final List<PaperPositionRow> upserts = new ArrayList<>();
        final List<String> deleted = new ArrayList<>();

        FakePositions() {
            super(null);
        }

        @Override
        public Optional<PaperPositionRow> find(String secCode) {
            return Optional.ofNullable(rows.get(secCode));
        }

        @Override
        public void upsert(PaperPositionRow row) {
            upserts.add(row);
            rows.put(row.secCode(), row);
        }

        @Override
        public void delete(String secCode) {
            deleted.add(secCode);
            rows.remove(secCode);
        }
    }

    /** In-memory {@link CashStore}: records every {@code adjust}. */
    private static final class FakeCash extends CashStore {
        final List<BigDecimal> adjustments = new ArrayList<>();

        FakeCash() {
            super(null);
        }

        @Override
        public void adjust(Ccy currency, BigDecimal delta) {
            assertEquals(Ccy.KZT, currency);
            adjustments.add(delta);
        }
    }

    /** In-memory {@link LedgerStore}: records every call. */
    private static final class FakeLedger extends LedgerStore {
        final List<TradeRecord> trades = new ArrayList<>();
        final List<BigDecimal> taxGains = new ArrayList<>();
        boolean pnlWritten;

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
            taxGains.add(realizedGainKzt);
        }

        @Override
        public void addRealizedPnl(LocalDate date, BigDecimal realizedKzt) {
            pnlWritten = true;
        }
    }

    /** {@link TradeQueryStore} is consulted only for execution-driven sells; these tests pass no execution id. */
    private static final class FakeTrades extends TradeQueryStore {
        FakeTrades() {
            super(null);
        }

        @Override
        public List<OpeningBuy> openingBuys(String symbol, Instant openedAt) {
            throw new AssertionError("no execution id was given");
        }

        @Override
        public int setResultR(long executionId, BigDecimal resultR) {
            throw new AssertionError("no execution id was given");
        }
    }
}
