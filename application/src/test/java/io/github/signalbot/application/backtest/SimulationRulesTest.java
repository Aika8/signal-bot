package io.github.signalbot.application.backtest;

import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.RejectionReason;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.EarningsEvent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BT-012: trailing exits, the risk limits through {@code RiskLimitEvaluator} and the earnings blackout, on hand-made
 * series. Day 0 is Monday 2024-01-01, so day 24 is a Thursday and day 28 the Monday after it. Unless a test says
 * otherwise a symbol is flat at 50 (high 51, low 49: ATR 2), so an entry at the open is 50.05 with a stop at 46.05.
 */
class SimulationRulesTest {

    private static final LocalDate FIRST = LocalDate.of(2024, 1, 1);
    private static final int LAST = 35;
    private static final FeeFunction CENT_PER_SHARE = (qty, notional) -> qty.multiply(new BigDecimal("0.01"));

    private static LocalDate day(int i) {
        return FIRST.plusDays(i);
    }

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static DailyBar bar(int i, String open, String high, String low, String close) {
        return new DailyBar(day(i), d(open), d(high), d(low), d(close), 1_000_000);
    }

    /** Flat at 50 (high 51, low 49) except the given days, which take the given bars. */
    private static List<DailyBar> flatExcept(Map<Integer, DailyBar> special) {
        List<DailyBar> bars = new ArrayList<>();
        for (int i = 0; i <= LAST; i++) {
            bars.add(special.getOrDefault(i, bar(i, "50", "51", "49", "50")));
        }
        return bars;
    }

    private static List<DailyBar> flat() {
        return flatExcept(Map.of());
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

    private static Simulation.Result run(SimulationConfig config, Map<String, List<DailyBar>> bars,
                                         Map<Integer, List<String>> script) {
        List<ListedUniverse.Listing> listings = bars.keySet().stream()
                .map(symbol -> new ListedUniverse.Listing(symbol, day(0), null))
                .toList();
        Map<LocalDate, List<String>> byDay = new java.util.HashMap<>();
        script.forEach((i, symbols) -> byDay.put(day(i), symbols));
        return new Simulation(config).run(new ScriptedRule(byDay), new ListedUniverse(listings), bars, bars,
                day(24), day(LAST));
    }

    private static SimulationConfig.Builder defaults() {
        return SimulationConfig.builder(d("100000"), CENT_PER_SHARE);
    }

    private static void assertSame(String expected, BigDecimal actual, String what) {
        assertEquals(0, d(expected).compareTo(actual), what + ": expected " + expected + ", was " + actual);
    }

    @Test
    void builderDefaultsAreThoseOfD010() {
        SimulationConfig config = defaults().build();

        assertTrue(config.trailing());
        assertEquals(BarFills.SLIPPAGE_BPS, config.slippageBps());
        assertEquals(RiskLimits.defaults(), config.limits());
        assertNull(config.earnings());
        assertNull(new SimulationConfig(d("100000"), false, 10, CENT_PER_SHARE, RiskLimits.defaults()).earnings());
    }

    /**
     * Entry 50.05, stop 46.05: R 4, activation 58.05, offset ATR 2. Day 27 reaches 60 (activation, best 60) and
     * closes at 59; day 28 opens at 59 (not below 58) and its low 57 is: exit at 60 − 2 = 58, less 10 bps.
     */
    @Test
    void trailingOnArmsTheTrailingExitAndLeavesThroughIt() {
        List<DailyBar> bars = flatExcept(Map.of(
                27, bar(27, "55", "60", "54", "59"),
                28, bar(28, "59", "59", "57", "57.5")));
        Map<String, List<DailyBar>> series = Map.of("T", bars);
        Map<Integer, List<String>> script = Map.of(24, List.of("T"));

        Simulation.Result on = run(defaults().build(), series, script);

        assertEquals(1, on.trades().size());
        BacktestTrade trade = on.trades().get(0);
        assertEquals(ExitType.EXIT_TRAIL, trade.exitType());
        assertEquals(day(25), trade.entryDay());
        assertEquals(day(28), trade.exitDay());
        assertSame("50.05", trade.entry(), "entry");
        assertSame("46.05", trade.stop(), "stop");
        assertSame("57.942", trade.exit(), "best 60 − offset 2, less 10 bps");
        assertTrue(trade.r().signum() > 0, "a winner");

        Simulation.Result off = run(defaults().trailing(false).build(), series, script);
        assertTrue(off.trades().isEmpty(), "stop only: nothing fires");
        assertEquals(List.of("T"), off.openAtEnd());
    }

    @Test
    void heldSymbolIsNotEnteredAgain() {
        Simulation.Result result = run(defaults().trailing(false).build(), Map.of("P", flat()),
                Map.of(24, List.of("P"), 25, List.of("P"), 26, List.of("P")));

        assertEquals(List.of("P"), result.openAtEnd());
        assertTrue(result.trades().isEmpty());
        assertTrue(result.skippedRisk().isEmpty(), "a held symbol is not a rejection");
        // one buy only: cash after day 25 stays the cash of every later day
        BigDecimal cashAfterEntry = result.days().get(1).cash();
        for (Simulation.Day day : result.days().subList(1, result.days().size())) {
            assertSame(cashAfterEntry.toPlainString(), day.cash(), day.day().toString());
        }
    }

    @Test
    void maxOpenPositionsRejectsTheEntry() {
        RiskLimits onePosition = new RiskLimits(2, Duration.ofHours(24), d("0.30"), 1, d("0.03"));
        Simulation.Result result = run(defaults().limits(onePosition).build(), Map.of("P", flat(), "Q", flat()),
                Map.of(24, List.of("P"), 25, List.of("Q")));

        assertEquals(List.of("P"), result.openAtEnd());
        assertEquals(Map.of(RejectionReason.MAX_OPEN_POSITIONS, 1), result.skippedRisk());
    }

    /**
     * P enters on day 25 and its low 40 stops it on the entry bar: one entry and one exit, so day 25 has 2 trades and
     * the default limit of 2 a day rejects Q decided that day. The count starts again on day 26.
     */
    @Test
    void tradesPerDayCountEntriesAndExits() {
        Map<String, List<DailyBar>> series = Map.of(
                "P", flatExcept(Map.of(25, bar(25, "50", "51", "40", "45"))),
                "Q", flat());

        Simulation.Result result = run(defaults().trailing(false).build(), series,
                Map.of(24, List.of("P"), 25, List.of("Q"), 26, List.of("Q")));

        assertEquals(1, result.trades().size());
        assertEquals(day(25), result.trades().get(0).exitDay());
        assertEquals(Map.of(RejectionReason.MAX_TRADES_PER_DAY, 1), result.skippedRisk());
        assertEquals(List.of("Q"), result.openAtEnd(), "Q decided on day 26 enters on day 27");
    }

    /**
     * P (entry 50.05, about 249 shares) gaps to 30 on day 27, far below its stop 46.05: a realised loss of about
     * 5 % of the equity at the close of day 26, beyond the 3 % daily loss stop, so Q decided on day 27 is rejected.
     * Q decided on day 28 enters.
     */
    @Test
    void dailyLossStopRejectsEntriesOnTheDayOfTheLoss() {
        Map<String, List<DailyBar>> series = Map.of(
                "P", flatExcept(Map.of(27, bar(27, "30", "31", "29", "30"))),
                "Q", flat());

        Simulation.Result result = run(defaults().trailing(false).build(), series,
                Map.of(24, List.of("P"), 27, List.of("Q"), 28, List.of("Q")));

        assertEquals(1, result.trades().size());
        BacktestTrade loss = result.trades().get(0);
        assertEquals(day(27), loss.exitDay());
        Simulation.Day day26 = result.days().get(2);
        assertEquals(day(26), day26.day());
        assertTrue(loss.netResult().negate().compareTo(day26.equity().multiply(d("0.03"))) > 0,
                "the loss is beyond 3 % of the previous close's equity: " + loss.netResult());
        assertEquals(Map.of(RejectionReason.DAILY_LOSS_STOP, 1), result.skippedRisk());
        assertEquals(List.of("Q"), result.openAtEnd());
    }

    /**
     * P reports on day 28 (Monday), two trading days after the decision on day 24 (Thursday): blocked. Q reports on
     * day 35, beyond the window: entered on day 26 after its decision on day 25.
     */
    @Test
    void earningsBlackoutSkipsTheEntryWithEarningsData() {
        Map<String, List<EarningsEvent>> earnings = Map.of(
                "P", List.of(new EarningsEvent("P", day(28))),
                "Q", List.of(new EarningsEvent("Q", day(35))));

        Simulation.Result result = run(defaults().trailing(false).earnings(earnings).build(),
                Map.of("P", flat(), "Q", flat()), Map.of(24, List.of("P"), 25, List.of("Q")));

        assertEquals(1, result.skippedEarnings());
        assertEquals(List.of("Q"), result.openAtEnd());
        assertTrue(result.skippedRisk().isEmpty());
        assertEquals(Simulation.BLACKOUT_APPLIED, result.earningsBlackout());
    }

    @Test
    void withoutEarningsDataTheBlackoutIsNotAppliedAndTheResultSaysSo() {
        Simulation.Result result = run(defaults().trailing(false).build(), Map.of("P", flat()),
                Map.of(24, List.of("P")));

        assertEquals(0, result.skippedEarnings());
        assertEquals(List.of("P"), result.openAtEnd());
        assertEquals("earnings blackout: not applied (no data)", result.earningsBlackout());
        assertFalse(result.earningsBlackout().equals(Simulation.BLACKOUT_APPLIED));
    }
}
