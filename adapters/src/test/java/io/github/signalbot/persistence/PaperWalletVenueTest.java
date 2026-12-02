package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.FeeBreakdown;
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
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Venue and currency of a paper BUY in {@link PaperWalletImpl}: {@code applyAt} takes both from the position already
 * held and falls back to {@link Venue#US} / {@link Ccy#USD} for a symbol not held. No database: the stores are
 * in-memory fakes built with a {@code null} client that record every write. FX is fixed at 500 KZT/USD and
 * 550 KZT/EUR, so a notional converted at the wrong rate shows; fees come from {@link FeeModel} with the
 * {@code application.yml} values (non-US 0.1 % of notional; US 0.005 USD per share + 1.00 USD per order).
 */
class PaperWalletVenueTest {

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
    void buyingMoreOfAnEurPositionOnKaseGlobalUsesTheEurRateAndThePercentageFee() {
        hold("SAP", "DE0007164600", Venue.KASE_GLOBAL, "10", "100", Ccy.EUR);

        PaperFill fill = wallet.applyAt(buy("SAP", "5"), new BigDecimal("120"));

        // notional: 120 * 5 * 550 (EUR) = 330000 -> 330000.0000; at the USD rate it would be 300000
        TradeRecord trade = onlyTrade();
        assertEquals(new BigDecimal("330000.0000"), trade.notionalKzt());
        assertEquals(Ccy.EUR, trade.currency());
        assertEquals(Action.BUY, trade.action());

        // fee: 0.1 % of 330000.0000 = 330.0000, nothing per share or per order (US would be 12.5 + 500 = 512.5)
        FeeBreakdown fee = fill.feeBreakdown();
        assertEquals("percentage", fee.model());
        assertEquals(new BigDecimal("330.0000"), fee.percentageKzt());
        assertEquals(0, BigDecimal.ZERO.compareTo(fee.perShareKzt()));
        assertEquals(0, BigDecimal.ZERO.compareTo(fee.perOrderKzt()));
        assertEquals(new BigDecimal("330.0000"), fee.totalKzt());
        assertEquals(new BigDecimal("330.0000"), trade.feeKzt());

        // cash pays notional + fee, in KZT, once
        assertEquals(List.of(new BigDecimal("-330330.0000")), cash.adjustments);

        // the position keeps venue, currency, ISIN and openedAt; average (10*100 + 5*120) / 15 = 106.666667
        PaperPositionRow row = onlyUpsert();
        assertEquals(Venue.KASE_GLOBAL, row.venue());
        assertEquals(Ccy.EUR, row.priceCurrency());
        assertEquals("DE0007164600", row.isin());
        assertEquals(OPENED_AT, row.openedAt());
        assertEquals(0, new BigDecimal("15").compareTo(row.quantity()));
        assertEquals(new BigDecimal("106.666667"), row.avgEntryPrice());
    }

    @Test
    void buyingMoreOfAKztPositionOnKaseUsesRateOneAndThePercentageFee() {
        hold("KCEL", null, Venue.KASE, "100", "2000", Ccy.KZT);

        PaperFill fill = wallet.applyAt(buy("KCEL", "50"), new BigDecimal("2100"));

        // notional: 2100 * 50 * 1 = 105000 -> 105000.0000; fee 0.1 % = 105.0000
        TradeRecord trade = onlyTrade();
        assertEquals(new BigDecimal("105000.0000"), trade.notionalKzt());
        assertEquals(Ccy.KZT, trade.currency());
        assertEquals("percentage", fill.feeBreakdown().model());
        assertEquals(new BigDecimal("105.0000"), fill.feeBreakdown().totalKzt());
        assertEquals(List.of(new BigDecimal("-105105.0000")), cash.adjustments);

        PaperPositionRow row = onlyUpsert();
        assertEquals(Venue.KASE, row.venue());
        assertEquals(Ccy.KZT, row.priceCurrency());
        // (100*2000 + 50*2100) / 150 = 2033.333333
        assertEquals(new BigDecimal("2033.333333"), row.avgEntryPrice());
    }

    @Test
    void aFirstBuyOfASymbolNotHeldIsBookedOnTheUsVenueInUsd() {
        PaperFill fill = wallet.applyAt(buy("NVDA", "10"), new BigDecimal("100"));

        // notional: 100 * 10 * 500 (USD) = 500000 -> 500000.0000
        TradeRecord trade = onlyTrade();
        assertEquals(new BigDecimal("500000.0000"), trade.notionalKzt());
        assertEquals(Ccy.USD, trade.currency());

        // US fee: 0.005 * 10 * 500 = 25.0000 per share + 1.00 * 500 = 500.0000 per order
        FeeBreakdown fee = fill.feeBreakdown();
        assertEquals("us-per-share", fee.model());
        assertEquals(new BigDecimal("25.0000"), fee.perShareKzt());
        assertEquals(new BigDecimal("500.0000"), fee.perOrderKzt());
        assertEquals(0, BigDecimal.ZERO.compareTo(fee.percentageKzt()));
        assertEquals(new BigDecimal("525.0000"), fee.totalKzt());
        assertEquals(List.of(new BigDecimal("-500525.0000")), cash.adjustments);

        PaperPositionRow row = onlyUpsert();
        assertEquals("NVDA", row.secCode());
        assertEquals(Venue.US, row.venue());
        assertEquals(Ccy.USD, row.priceCurrency());
        assertNull(row.isin());
        assertEquals(0, new BigDecimal("10").compareTo(row.quantity()));
        assertEquals(0, new BigDecimal("100").compareTo(row.avgEntryPrice()));
    }

    @Test
    void aFirstBuyIsUsAndUsdEvenWhileANonUsEurPositionIsHeld() {
        hold("SAP", "DE0007164600", Venue.KASE_GLOBAL, "10", "100", Ccy.EUR);
        PaperPositionRow sapBefore = positions.rows.get("SAP");

        // pinned as the code does it: venue and currency come only from the same symbol's position
        PaperFill fill = wallet.applyAt(buy("ASML", "2"), new BigDecimal("700"));

        TradeRecord trade = onlyTrade();
        assertEquals(Ccy.USD, trade.currency());
        // 700 * 2 * 500 = 700000 -> 700000.0000
        assertEquals(new BigDecimal("700000.0000"), trade.notionalKzt());
        assertEquals("us-per-share", fill.feeBreakdown().model());

        PaperPositionRow row = onlyUpsert();
        assertEquals("ASML", row.secCode());
        assertEquals(Venue.US, row.venue());
        assertEquals(Ccy.USD, row.priceCurrency());
        assertEquals(sapBefore, positions.rows.get("SAP"));
    }

    private TradeRecord onlyTrade() {
        assertEquals(1, ledger.trades.size(), "exactly one trade");
        return ledger.trades.get(0);
    }

    private PaperPositionRow onlyUpsert() {
        assertEquals(1, positions.upserts.size(), "exactly one position upsert");
        return positions.upserts.get(0);
    }

    /** Seeds a held position directly, so the fakes' write logs start empty. */
    private void hold(String symbol, String isin, Venue venue, String qty, String avg, Ccy ccy) {
        positions.rows.put(symbol, new PaperPositionRow(symbol, isin, venue, new BigDecimal(qty),
                new BigDecimal(avg), ccy, OPENED_AT));
    }

    private static Verdict buy(String symbol, String qty) {
        return new Verdict(symbol, Action.BUY, new BigDecimal(qty), null, null, null, 0.7, "test",
                Instant.now().plusSeconds(3600));
    }

    /** In-memory {@link PositionStore}: one row per symbol, writes recorded. */
    private static final class FakePositions extends PositionStore {
        final Map<String, PaperPositionRow> rows = new HashMap<>();
        final List<PaperPositionRow> upserts = new ArrayList<>();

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
            throw new AssertionError("a BUY never deletes a position");
        }
    }

    /** In-memory {@link CashStore}: records every {@code adjust}; cash settles only in KZT. */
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

    /** In-memory {@link LedgerStore}: records trades; a BUY accrues no tax and books no realised P&L. */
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
            throw new AssertionError("a BUY books no realised P&L");
        }
    }

    /** {@link TradeQueryStore} is consulted only for execution-driven sells; these tests are BUYs. */
    private static final class FakeTrades extends TradeQueryStore {
        FakeTrades() {
            super(null);
        }

        @Override
        public List<OpeningBuy> openingBuys(String symbol, Instant openedAt) {
            throw new AssertionError("not consulted on a BUY");
        }

        @Override
        public int setResultR(long executionId, BigDecimal resultR) {
            throw new AssertionError("not consulted on a BUY");
        }
    }
}
