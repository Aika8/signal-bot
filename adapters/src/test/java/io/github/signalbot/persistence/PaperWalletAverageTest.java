package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.PaperFill;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the weighted average entry of {@link PaperWalletImpl} (scale 6, HALF_UP) across several BUYs, and that a
 * partial SELL keeps the average and {@code openedAt} and books its realised gain against the average.
 * No database: the stores are in-memory fakes built with a {@code null} client. FX is fixed at 500 KZT/USD,
 * fees and tax are the {@code application.yml} values (0.005 USD/share, 1.00 USD/order, 10 % tax).
 * Every expected value is worked out by hand in the comments.
 */
class PaperWalletAverageTest {

    private static final String SYMBOL = "AAPL";

    private FakePositions positions;
    private FakeLedger ledger;
    private PaperWalletImpl wallet;

    @BeforeEach
    void setUp() {
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
        PaperWalletProperties props = new PaperWalletProperties(
                new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        positions = new FakePositions();
        ledger = new FakeLedger();
        wallet = new PaperWalletImpl(null, positions, new FakeCash(), ledger, fx, new FeeModel(fx, props), props,
                new FakeTrades());
    }

    @Test
    void secondBuyAveragesByQuantityAndKeepsTheFirstOpenedAt() {
        wallet.applyAt(verdict(Action.BUY, "10"), new BigDecimal("100"));
        Instant firstOpenedAt = positions.current().openedAt();
        assertNotNull(firstOpenedAt);

        wallet.applyAt(verdict(Action.BUY, "30"), new BigDecimal("120"));

        // (10 * 100 + 30 * 120) / 40 = (1000 + 3600) / 40 = 4600 / 40 = 115 -> 115.000000 at scale 6
        PaperPositionRow pos = positions.current();
        assertEquals(0, new BigDecimal("40").compareTo(pos.quantity()));
        assertEquals(new BigDecimal("115.000000"), pos.avgEntryPrice());
        assertEquals(firstOpenedAt, pos.openedAt());
    }

    @Test
    void partialSellKeepsAverageAndOpenedAtAndRealisesAgainstTheAverage() {
        wallet.applyAt(verdict(Action.BUY, "10"), new BigDecimal("100"));
        Instant firstOpenedAt = positions.current().openedAt();
        wallet.applyAt(verdict(Action.BUY, "30"), new BigDecimal("120"));

        PaperFill fill = wallet.applyAt(verdict(Action.SELL, "15"), new BigDecimal("130"));

        // remaining 40 - 15 = 25, average unchanged, openedAt of the first BUY
        PaperPositionRow pos = positions.current();
        assertEquals(0, new BigDecimal("25").compareTo(pos.quantity()));
        assertEquals(new BigDecimal("115.000000"), pos.avgEntryPrice());
        assertEquals(firstOpenedAt, pos.openedAt());
        assertTrue(positions.deleted.isEmpty(), "a partial sell must not delete the position");

        // realised: (130 - 115.000000) * 15 * 500 = 15 * 15 * 500 = 112500 -> 112500.0000 (KZT scale 4)
        // (FIFO would give ((130-100)*10 + (130-120)*5) * 500 = 175000; the first-buy price 100 would give 225000)
        BigDecimal expectedGain = new BigDecimal("112500.0000");
        assertEquals(expectedGain, fill.realizedGain());
        TradeRecord sell = ledger.trades.get(2);
        assertEquals(Action.SELL, sell.action());
        assertEquals(0, new BigDecimal("15").compareTo(sell.quantity()));
        assertEquals(expectedGain, sell.realizedGainKzt());
        // tax: 112500.0000 * 0.10 = 11250.0000
        assertEquals(new BigDecimal("11250.0000"), sell.taxKzt());
        assertEquals(List.of(expectedGain), ledger.taxGains);
        assertEquals(List.of(expectedGain), ledger.pnl);
    }

    @Test
    void threeBuysWithANonTerminatingDivisionRoundToSixPlaces() {
        wallet.applyAt(verdict(Action.BUY, "1"), new BigDecimal("100"));
        wallet.applyAt(verdict(Action.BUY, "1"), new BigDecimal("100"));
        // (1 * 100 + 1 * 100) / 2 = 100 -> 100.000000
        assertEquals(new BigDecimal("100.000000"), positions.current().avgEntryPrice());

        wallet.applyAt(verdict(Action.BUY, "1"), new BigDecimal("101"));

        // (2 * 100.000000 + 1 * 101) / 3 = 301 / 3 = 100.333333... -> 100.333333 (HALF_UP, digit 7 is a 3)
        PaperPositionRow pos = positions.current();
        assertEquals(0, new BigDecimal("3").compareTo(pos.quantity()));
        assertEquals(new BigDecimal("100.333333"), pos.avgEntryPrice());
    }

    @Test
    void nonTerminatingAverageRoundsHalfUpAndTheRoundedAverageIsWhatASellUses() {
        wallet.applyAt(verdict(Action.BUY, "1"), new BigDecimal("100"));
        wallet.applyAt(verdict(Action.BUY, "2"), new BigDecimal("101"));

        // (1 * 100 + 2 * 101) / 3 = 302 / 3 = 100.6666666... -> 100.666667 (HALF_UP rounds the 6th place up)
        assertEquals(new BigDecimal("100.666667"), positions.current().avgEntryPrice());

        PaperFill fill = wallet.applyAt(verdict(Action.SELL, "1"), new BigDecimal("102"));

        // realised: (102 - 100.666667) * 1 * 500 = 1.333333 * 500 = 666.6665 -> 666.6665 (exact at scale 4)
        // (the unrounded average 302/3 would give 666.6666...7 -> 666.6667)
        assertEquals(new BigDecimal("666.6665"), fill.realizedGain());
        PaperPositionRow pos = positions.current();
        assertEquals(0, new BigDecimal("2").compareTo(pos.quantity()));
        assertEquals(new BigDecimal("100.666667"), pos.avgEntryPrice());
    }

    private static Verdict verdict(Action action, String qty) {
        return new Verdict(SYMBOL, action, new BigDecimal(qty), null, null, null, 0.7, "test",
                Instant.now().plusSeconds(3600));
    }

    /** In-memory {@link PositionStore}: one row per symbol. */
    private static final class FakePositions extends PositionStore {
        final Map<String, PaperPositionRow> rows = new HashMap<>();
        final List<String> deleted = new ArrayList<>();

        FakePositions() {
            super(null);
        }

        PaperPositionRow current() {
            PaperPositionRow row = rows.get(SYMBOL);
            assertNotNull(row, "position " + SYMBOL + " should exist");
            return row;
        }

        @Override
        public Optional<PaperPositionRow> find(String secCode) {
            return Optional.ofNullable(rows.get(secCode));
        }

        @Override
        public void upsert(PaperPositionRow row) {
            // stored as given, so the openedAt checks pin what the wallet itself passes
            rows.put(row.secCode(), row);
        }

        @Override
        public void delete(String secCode) {
            deleted.add(secCode);
            rows.remove(secCode);
        }
    }

    /** In-memory {@link CashStore}: only {@code adjust} is used by the wallet. */
    private static final class FakeCash extends CashStore {
        final Map<Ccy, BigDecimal> balances = new HashMap<>();

        FakeCash() {
            super(null);
        }

        @Override
        public void adjust(Ccy currency, BigDecimal delta) {
            balances.merge(currency, delta, BigDecimal::add);
        }
    }

    /** In-memory {@link LedgerStore}: records every call. */
    private static final class FakeLedger extends LedgerStore {
        final List<TradeRecord> trades = new ArrayList<>();
        final List<BigDecimal> taxGains = new ArrayList<>();
        final List<BigDecimal> pnl = new ArrayList<>();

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
            pnl.add(realizedKzt);
        }
    }

    /** {@link TradeQueryStore} is consulted only for execution-driven sells; these tests pass no execution id. */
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
            throw new AssertionError("no execution id was given");
        }
    }
}
