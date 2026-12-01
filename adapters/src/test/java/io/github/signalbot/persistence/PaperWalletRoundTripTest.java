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
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins a full round trip of {@link PaperWalletImpl#applyAt(Verdict, BigDecimal, Long)} on the US venue in USD:
 * one BUY, then a SELL of the whole position, with in-memory stores (no database).
 *
 * <p>Fixed configuration: USD/KZT = 525, US fee = 0.005 USD per share + 1.00 USD per order, tax rate 10 %.
 * Every expected value below is worked out by hand in the comments.
 */
class PaperWalletRoundTripTest {

    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final long BUY_EXECUTION = 41L;
    private static final long SELL_EXECUTION = 42L;

    private final FakePositionStore positions = new FakePositionStore();
    private final FakeCashStore cash = new FakeCashStore();
    private final FakeLedgerStore ledger = new FakeLedgerStore();
    private final FakeTradeQueryStore trades = new FakeTradeQueryStore();
    private final PaperWalletImpl wallet = wallet();

    @Test
    void buyThenFullSellWithAGainSettlesCashPnlAndTax() {
        Instant before = Instant.now();
        // BUY 10 @ 100 USD: notional 10 * 100 * 525 = 525,000 KZT.
        // Fee: per share 0.005 * 10 * 525 = 26.25, per order 1.00 * 525 = 525 → 551.25 KZT.
        wallet.applyAt(verdict(Action.BUY), new BigDecimal("100"), BUY_EXECUTION);

        assertTrue(positions.rows.containsKey("AAPL"), "position opened");
        // Cash after BUY: −525,000 − 551.25 = −525,551.25.
        assertEquals(0, cash.balance(Ccy.KZT).compareTo(new BigDecimal("-525551.25")));

        // SELL 10 @ 110 USD: notional 10 * 110 * 525 = 577,500 KZT, fee again 551.25 KZT.
        // Realised gain: (110 − 100) * 10 * 525 = 52,500 KZT; tax 10 % = 5,250 KZT.
        PaperFill fill = wallet.applyAt(verdict(Action.SELL), new BigDecimal("110"), SELL_EXECUTION);
        Instant after = Instant.now();

        assertFalse(positions.rows.containsKey("AAPL"), "full sell deletes the position");
        assertEquals(List.of("AAPL"), positions.deleted);

        // Cash: −525,000 − 551.25 + 577,500 − 551.25 = 51,397.50.
        assertEquals(0, cash.balance(Ccy.KZT).compareTo(new BigDecimal("51397.50")));
        assertEquals(List.of(Ccy.KZT, Ccy.KZT), cash.adjustedCurrencies, "cash settles in KZT only");

        assertEquals(2, ledger.trades.size());
        TradeRecord buy = ledger.trades.get(0);
        assertEquals(Action.BUY, buy.action());
        assertEquals(0, buy.quantity().compareTo(new BigDecimal("10")));
        assertEquals(0, buy.fillPrice().compareTo(new BigDecimal("100")));
        assertEquals(0, buy.notionalKzt().compareTo(new BigDecimal("525000")));
        assertEquals(0, buy.feeKzt().compareTo(new BigDecimal("551.25")));
        assertEquals(0, buy.realizedGainKzt().signum());
        assertEquals(0, buy.taxKzt().signum());
        assertEquals(Ccy.USD, buy.currency());
        assertEquals(BUY_EXECUTION, buy.executionId());

        TradeRecord sell = ledger.trades.get(1);
        assertEquals(Action.SELL, sell.action());
        assertEquals(0, sell.quantity().compareTo(new BigDecimal("10")));
        assertEquals(0, sell.fillPrice().compareTo(new BigDecimal("110")));
        assertEquals(0, sell.notionalKzt().compareTo(new BigDecimal("577500")));
        assertEquals(0, sell.feeKzt().compareTo(new BigDecimal("551.25")));
        assertEquals(0, sell.realizedGainKzt().compareTo(new BigDecimal("52500")));
        assertEquals(0, sell.taxKzt().compareTo(new BigDecimal("5250")));
        assertEquals(Ccy.USD, sell.currency());
        assertEquals(SELL_EXECUTION, sell.executionId());

        // Tax row: once, for the SELL's trade id (the second id handed out), gain 52,500, tax 5,250.
        assertEquals(1, ledger.taxCalls.size());
        TaxCall tax = ledger.taxCalls.get(0);
        assertEquals(2L, tax.tradeId());
        assertEquals(0, tax.gainKzt().compareTo(new BigDecimal("52500")));
        assertEquals(0, tax.taxKzt().compareTo(new BigDecimal("5250")));

        // Daily P&L: once, the realised gain, on the Almaty date of the SELL's filledAt.
        assertEquals(1, ledger.pnlCalls.size());
        PnlCall pnl = ledger.pnlCalls.get(0);
        assertTrue(!sell.filledAt().isBefore(before) && !sell.filledAt().isAfter(after));
        assertEquals(LocalDate.ofInstant(sell.filledAt(), ALMATY), pnl.date());
        assertEquals(0, pnl.realizedKzt().compareTo(new BigDecimal("52500")));

        // No opening BUY with a 1R → no result in R is written.
        assertTrue(trades.resultRWrites.isEmpty());

        assertEquals(0, fill.realizedKzt().compareTo(new BigDecimal("52500")));
        assertEquals(0, fill.taxKzt().compareTo(new BigDecimal("5250")));
    }

    @Test
    void buyThenFullSellWithALossBooksNoTaxAndANegativePnl() {
        // BUY 10 @ 100 USD: as above, cash −525,551.25 KZT.
        wallet.applyAt(verdict(Action.BUY), new BigDecimal("100"), BUY_EXECUTION);

        // SELL 10 @ 90 USD: notional 10 * 90 * 525 = 472,500 KZT, fee 551.25 KZT.
        // Realised: (90 − 100) * 10 * 525 = −52,500 KZT; no tax on a loss.
        wallet.applyAt(verdict(Action.SELL), new BigDecimal("90"), SELL_EXECUTION);

        assertFalse(positions.rows.containsKey("AAPL"), "full sell deletes the position");
        // Cash: −525,000 − 551.25 + 472,500 − 551.25 = −53,602.50.
        assertEquals(0, cash.balance(Ccy.KZT).compareTo(new BigDecimal("-53602.50")));

        TradeRecord sell = ledger.trades.get(1);
        assertEquals(SELL_EXECUTION, sell.executionId());
        assertEquals(0, sell.realizedGainKzt().compareTo(new BigDecimal("-52500")));
        assertEquals(0, sell.taxKzt().signum());
        assertTrue(ledger.taxCalls.isEmpty(), "no tax row for a loss");

        assertEquals(1, ledger.pnlCalls.size());
        PnlCall pnl = ledger.pnlCalls.get(0);
        assertEquals(LocalDate.ofInstant(sell.filledAt(), ALMATY), pnl.date());
        assertEquals(0, pnl.realizedKzt().compareTo(new BigDecimal("-52500")));
    }

    private PaperWalletImpl wallet() {
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("525"), new BigDecimal("565")));
        PaperWalletProperties props = new PaperWalletProperties(
                new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        // The feed provider is only used by apply(Verdict); applyAt never touches it.
        return new PaperWalletImpl(null, positions, cash, ledger, fx, new FeeModel(fx, props), props, trades);
    }

    private static Verdict verdict(Action action) {
        return new Verdict("AAPL", action, new BigDecimal("10"), null, null, null,
                0.9, "round trip test", Instant.now().plusSeconds(300));
    }

    // ---- in-memory fakes: built with a null JdbcClient, every method PaperWalletImpl uses is overridden ----

    static final class FakePositionStore extends PositionStore {
        final Map<String, PaperPositionRow> rows = new HashMap<>();
        final List<String> deleted = new ArrayList<>();

        FakePositionStore() {
            super(null);
        }

        @Override
        public Optional<PaperPositionRow> find(String secCode) {
            return Optional.ofNullable(rows.get(secCode));
        }

        @Override
        public List<PaperPositionRow> findAll() {
            return List.copyOf(rows.values());
        }

        @Override
        public void upsert(PaperPositionRow row) {
            rows.put(row.secCode(), row);
        }

        @Override
        public void delete(String secCode) {
            rows.remove(secCode);
            deleted.add(secCode);
        }
    }

    static final class FakeCashStore extends CashStore {
        final Map<Ccy, BigDecimal> balances = new EnumMap<>(Ccy.class);
        final List<Ccy> adjustedCurrencies = new ArrayList<>();

        FakeCashStore() {
            super(null);
        }

        BigDecimal balance(Ccy ccy) {
            return balances.getOrDefault(ccy, BigDecimal.ZERO);
        }

        @Override
        public List<CashRow> findAll() {
            return balances.entrySet().stream()
                    .map(e -> new CashRow(e.getKey(), e.getValue(), BigDecimal.ZERO))
                    .toList();
        }

        @Override
        public void setBalance(Ccy currency, BigDecimal amount) {
            balances.put(currency, amount);
        }

        @Override
        public void adjust(Ccy currency, BigDecimal delta) {
            balances.merge(currency, delta, BigDecimal::add);
            adjustedCurrencies.add(currency);
        }
    }

    record TaxCall(long tradeId, BigDecimal gainKzt, BigDecimal taxKzt) {
    }

    record PnlCall(LocalDate date, BigDecimal realizedKzt) {
    }

    static final class FakeLedgerStore extends LedgerStore {
        final List<TradeRecord> trades = new ArrayList<>();
        final List<TaxCall> taxCalls = new ArrayList<>();
        final List<PnlCall> pnlCalls = new ArrayList<>();

        FakeLedgerStore() {
            super(null);
        }

        @Override
        public long insertTrade(TradeRecord t) {
            trades.add(t);
            return trades.size();
        }

        @Override
        public void accrueTax(long tradeId, BigDecimal realizedGainKzt, BigDecimal taxKzt) {
            taxCalls.add(new TaxCall(tradeId, realizedGainKzt, taxKzt));
        }

        @Override
        public void addRealizedPnl(LocalDate date, BigDecimal realizedKzt) {
            pnlCalls.add(new PnlCall(date, realizedKzt));
        }
    }

    /** No opening BUY carries a 1R here, so the SELL's result in R stays unset. */
    static final class FakeTradeQueryStore extends TradeQueryStore {
        final List<Long> resultRWrites = new ArrayList<>();

        FakeTradeQueryStore() {
            super(null);
        }

        @Override
        public List<OpeningBuy> openingBuys(String symbol, Instant openedAt) {
            return List.of();
        }

        @Override
        public int setResultR(long executionId, BigDecimal resultR) {
            resultRWrites.add(executionId);
            return 1;
        }
    }
}
