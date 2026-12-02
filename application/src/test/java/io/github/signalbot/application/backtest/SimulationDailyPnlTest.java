package io.github.signalbot.application.backtest;

import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.RejectionReason;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AUTO-20261201-4: the backtest's daily loss stop reads the same quantity as the live path — gross realised result
 * (before fees) of the trades closed on the day ÷ the marked equity after the day's close — not the net result
 * ÷ the previous close's equity.
 *
 * <p>Day 0 is Monday 2024-01-01. P and Q are flat at 50 (high 51, low 49: ATR 2) unless a day says otherwise, so P
 * decided on day 24 enters on day 25 at 50.05 with a stop at 46.05. On day 27 P gaps down to an open of 38.2 and is
 * stopped at that open less 10 bps: a gross loss just above 3 % of the equity after day 27's close, but, even with
 * both fees added, just below 3 % of the equity at day 26's close.
 */
class SimulationDailyPnlTest {

    private static final LocalDate FIRST = LocalDate.of(2024, 1, 1);
    private static final int LAST = 35;
    private static final FeeFunction CENT_PER_SHARE = (qty, notional) -> qty.multiply(new BigDecimal("0.01"));
    private static final BigDecimal THREE_PCT = new BigDecimal("0.03");

    private static LocalDate day(int i) {
        return FIRST.plusDays(i);
    }

    private static DailyBar bar(int i, String open, String high, String low, String close) {
        return new DailyBar(day(i), new BigDecimal(open), new BigDecimal(high), new BigDecimal(low),
                new BigDecimal(close), 1_000_000);
    }

    private static List<DailyBar> flatExcept(Map<Integer, DailyBar> special) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            bars.add(special.getOrDefault(i, bar(i, "50", "51", "49", "50")));
        }
        return bars;
    }

    /** Ranks the scripted symbols of a day in the given order; nothing on other days. */
    private record ScriptedRule(Map<LocalDate, List<String>> script) implements EntryRule {
        @Override
        public String id() {
            return "SCRIPT";
        }

        @Override
        public Map<String, String> parameters() {
            return Map.of();
        }

        @Override
        public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
            List<String> order = script.getOrDefault(day, List.of());
            List<Candidate> ranked = new ArrayList<>();
            for (int i = 0; i < order.size(); i++) {
                if (inputs.containsKey(order.get(i))) {
                    ranked.add(new Candidate(order.get(i), BigDecimal.valueOf(order.size() - i), "scripted"));
                }
            }
            return ranked;
        }
    }

    private static Simulation.Day dayOf(Simulation.Result result, int i) {
        return result.days().stream().filter(d -> d.day().equals(day(i))).findFirst().orElseThrow();
    }

    @Test
    void grossLossOverCurrentEquityTriggersTheStopWhereNetOverPreviousCloseWouldNot() {
        Map<String, List<DailyBar>> series = Map.of(
                "P", flatExcept(Map.of(27, bar(27, "38.2", "38.5", "38", "38.2"))),
                "Q", flatExcept(Map.of()));
        Map<LocalDate, List<String>> script = new HashMap<>();
        script.put(day(24), List.of("P"));
        script.put(day(27), List.of("Q"));
        script.put(day(28), List.of("Q"));
        List<ListedUniverse.Listing> listings = series.keySet().stream()
                .map(symbol -> new ListedUniverse.Listing(symbol, day(0), null))
                .toList();
        SimulationConfig config = SimulationConfig.builder(new BigDecimal("100000"), CENT_PER_SHARE)
                .trailing(false).build();

        Simulation.Result result = new Simulation(config).run(new ScriptedRule(script),
                new ListedUniverse(listings), series, series, day(24), day(LAST));

        assertEquals(1, result.trades().size());
        BacktestTrade loss = result.trades().get(0);
        assertEquals("P", loss.symbol());
        assertEquals(day(27), loss.exitDay());

        BigDecimal grossLoss = loss.rawEntry().subtract(loss.rawExit())
                .multiply(BigDecimal.valueOf(loss.sharesAtEntry()));
        BigDecimal equityAfterClose = dayOf(result, 27).equity();
        BigDecimal equityPreviousClose = dayOf(result, 26).equity();
        assertTrue(grossLoss.compareTo(equityAfterClose.multiply(THREE_PCT)) > 0,
                "live definition: gross loss " + grossLoss + " is above 3 % of " + equityAfterClose);
        assertTrue(loss.netResult().negate().compareTo(equityPreviousClose.multiply(THREE_PCT)) < 0,
                "old definition: net loss " + loss.netResult() + " is below 3 % of " + equityPreviousClose);

        assertEquals(Map.of(RejectionReason.DAILY_LOSS_STOP, 1), result.skippedRisk());
        assertEquals(List.of("Q"), result.openAtEnd(), "Q decided on day 28 enters");
    }
}
