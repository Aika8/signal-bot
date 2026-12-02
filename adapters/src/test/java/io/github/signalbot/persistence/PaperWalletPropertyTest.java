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
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * A property test of {@link PaperWalletImpl} without a property-testing library: 300 random BUY/SELL steps over 3
 * symbols, driven by a {@link Random} with a fixed seed, against in-memory store fakes (no database). After every
 * step the wallet must agree with a model kept here in plain {@link BigDecimal} arithmetic:
 * <ul>
 *   <li>cash = start − Σ buy notional − Σ all fees + Σ sell notional;</li>
 *   <li>no quantity below zero, and each held quantity equals the model's;</li>
 *   <li>one {@code insertTrade} per step that did not throw;</li>
 *   <li>Σ realised = Σ (sell − average) × qty × FX.</li>
 * </ul>
 * Prices are 50.00–150.00 USD, quantities 1–20; a SELL is drawn only for a held symbol and sometimes asks for more
 * than is held (D-003 caps it). FX is fixed at 500 KZT/USD; fees come from {@link FeeModel} with the
 * {@code application.yml} values. A failure message names the seed and the step.
 */
class PaperWalletPropertyTest {

    private static final long SEED = 20261202L;
    private static final int STEPS = 300;
    private static final List<String> SYMBOLS = List.of("AAPL", "MSFT", "NVDA");
    private static final BigDecimal FX_USD = new BigDecimal("500");
    private static final BigDecimal START = new BigDecimal("1000000.0000");

    @Test
    void cashPositionsLedgerAndRealisedStayConsistentOverARandomSequence() {
        FxConverter fx = new FxConverter(new FxProperties(FX_USD, new BigDecimal("550")));
        PaperWalletProperties props = new PaperWalletProperties(
                START, new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        FakePositions positions = new FakePositions();
        FakeCash cash = new FakeCash(START);
        FakeLedger ledger = new FakeLedger();
        PaperWalletImpl wallet = new PaperWalletImpl(null, positions, cash, ledger, fx, new FeeModel(fx, props),
                props, new FakeTrades());

        Random random = new Random(SEED);
        // model: symbol -> {quantity, average}
        Map<String, BigDecimal> modelQty = new TreeMap<>();
        Map<String, BigDecimal> modelAvg = new HashMap<>();
        BigDecimal sumBuyNotional = BigDecimal.ZERO;
        BigDecimal sumSellNotional = BigDecimal.ZERO;
        BigDecimal sumFees = BigDecimal.ZERO;
        BigDecimal sumRealisedExpected = BigDecimal.ZERO;
        int stepsWithoutThrow = 0;
        int sells = 0;
        int oversizedSells = 0;

        for (int step = 0; step < STEPS; step++) {
            String where = "seed=" + SEED + " step=" + step;
            BigDecimal price = BigDecimal.valueOf(5000 + random.nextInt(10001), 2); // 50.00 .. 150.00
            BigDecimal requested = BigDecimal.valueOf(1 + random.nextInt(20));       // 1 .. 20
            boolean sell = !modelQty.isEmpty() && random.nextInt(100) < 45;
            String symbol;
            if (sell) {
                List<String> held = new ArrayList<>(modelQty.keySet());
                symbol = held.get(random.nextInt(held.size()));
                if (random.nextInt(4) == 0) {
                    requested = modelQty.get(symbol).add(BigDecimal.valueOf(1 + random.nextInt(10)));
                }
            } else {
                symbol = SYMBOLS.get(random.nextInt(SYMBOLS.size()));
            }
            Action action = sell ? Action.SELL : Action.BUY;

            PaperFill fill;
            try {
                fill = wallet.applyAt(verdict(symbol, action, requested), price);
            } catch (RuntimeException e) {
                throw new AssertionError(where + ": " + action + " " + requested + " " + symbol + " @ " + price
                        + " threw " + e, e);
            }
            stepsWithoutThrow++;

            BigDecimal qty;
            BigDecimal notional;
            if (sell) {
                BigDecimal held = modelQty.get(symbol);
                qty = requested.min(held);
                if (requested.compareTo(held) > 0) {
                    oversizedSells++;
                }
                sells++;
                notional = kzt(price.multiply(qty).multiply(FX_USD));
                BigDecimal realised = kzt(price.subtract(modelAvg.get(symbol)).multiply(qty).multiply(FX_USD));
                sumSellNotional = sumSellNotional.add(notional);
                sumRealisedExpected = sumRealisedExpected.add(realised);
                assertEquals(0, realised.compareTo(fill.realizedGain()), where + ": realised of this SELL");
                BigDecimal remaining = held.subtract(qty);
                if (remaining.signum() == 0) {
                    modelQty.remove(symbol);
                    modelAvg.remove(symbol);
                } else {
                    modelQty.put(symbol, remaining);
                }
            } else {
                qty = requested;
                notional = kzt(price.multiply(qty).multiply(FX_USD));
                sumBuyNotional = sumBuyNotional.add(notional);
                BigDecimal oldQty = modelQty.getOrDefault(symbol, BigDecimal.ZERO);
                BigDecimal oldAvg = modelAvg.getOrDefault(symbol, BigDecimal.ZERO);
                BigDecimal newQty = oldQty.add(qty);
                BigDecimal newAvg = oldQty.signum() == 0
                        ? price
                        : oldQty.multiply(oldAvg).add(qty.multiply(price)).divide(newQty, 6, RoundingMode.HALF_UP);
                modelQty.put(symbol, newQty);
                modelAvg.put(symbol, newAvg);
            }
            assertEquals(0, qty.compareTo(fill.quantity()), where + ": filled quantity");

            // the ledger: exactly one trade per step that did not throw, matching this step
            assertEquals(stepsWithoutThrow, ledger.trades.size(), where + ": one insertTrade per step");
            TradeRecord trade = ledger.trades.get(ledger.trades.size() - 1);
            assertEquals(action, trade.action(), where + ": ledger action");
            assertEquals(0, qty.compareTo(trade.quantity()), where + ": ledger quantity");
            assertEquals(0, notional.compareTo(trade.notionalKzt()), where + ": ledger notional");
            assertTrue(trade.feeKzt().signum() > 0, where + ": a fee is charged");
            assertEquals(0, trade.feeKzt().compareTo(fill.feeBreakdown().totalKzt()), where + ": ledger fee");
            sumFees = sumFees.add(trade.feeKzt());

            // cash = start − Σ buy notional − Σ all fees + Σ sell notional
            BigDecimal expectedCash = START.subtract(sumBuyNotional).subtract(sumFees).add(sumSellNotional);
            assertEquals(0, expectedCash.compareTo(cash.balance), where + ": cash " + cash.balance
                    + " expected " + expectedCash);

            // positions: never below zero, and the same as the model
            for (PaperPositionRow row : positions.rows.values()) {
                assertTrue(row.quantity().signum() > 0, where + ": " + row.secCode() + " quantity " + row.quantity());
            }
            assertEquals(modelQty.keySet(), new TreeMap<>(positions.rows).keySet(), where + ": held symbols");
            for (Map.Entry<String, BigDecimal> e : modelQty.entrySet()) {
                PaperPositionRow row = positions.rows.get(e.getKey());
                assertEquals(0, e.getValue().compareTo(row.quantity()), where + ": quantity of " + e.getKey());
                assertEquals(0, modelAvg.get(e.getKey()).compareTo(row.avgEntryPrice()),
                        where + ": average of " + e.getKey());
            }

            // Σ realised = Σ (sell − average) × qty × FX, in the ledger and in the daily P&L
            BigDecimal ledgerRealised = ledger.trades.stream()
                    .map(TradeRecord::realizedGainKzt).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertEquals(0, sumRealisedExpected.compareTo(ledgerRealised), where + ": Σ realised in the ledger");
            assertEquals(0, sumRealisedExpected.compareTo(ledger.pnlTotal), where + ": Σ realised P&L");
        }

        // the sequence really exercised what it claims to
        if (sells < 50 || oversizedSells < 5) {
            fail("seed=" + SEED + ": too few sells (" + sells + ") or oversized sells (" + oversizedSells + ")");
        }
    }

    private static BigDecimal kzt(BigDecimal amount) {
        return amount.setScale(4, RoundingMode.HALF_UP);
    }

    private static Verdict verdict(String symbol, Action action, BigDecimal qty) {
        return new Verdict(symbol, action, qty, null, null, null, 0.7, "property",
                Instant.now().plusSeconds(3600));
    }

    /** In-memory {@link PositionStore}: one row per symbol. */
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

    /** In-memory {@link CashStore}: a KZT balance moved by every {@code adjust}. */
    private static final class FakeCash extends CashStore {
        BigDecimal balance;

        FakeCash(BigDecimal start) {
            super(null);
            this.balance = start;
        }

        @Override
        public void adjust(Ccy currency, BigDecimal delta) {
            assertEquals(Ccy.KZT, currency);
            balance = balance.add(delta);
        }
    }

    /** In-memory {@link LedgerStore}: records every trade and sums the realised P&L. */
    private static final class FakeLedger extends LedgerStore {
        final List<TradeRecord> trades = new ArrayList<>();
        BigDecimal pnlTotal = BigDecimal.ZERO;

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
            pnlTotal = pnlTotal.add(realizedKzt);
        }
    }

    /** {@link TradeQueryStore} is consulted only for execution-driven sells; this test passes no execution id. */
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
