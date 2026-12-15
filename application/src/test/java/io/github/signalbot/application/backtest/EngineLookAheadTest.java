package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.rules.FiledTransaction;
import io.github.signalbot.application.backtest.rules.InsiderClusterRule;
import io.github.signalbot.application.backtest.rules.MomentumRule;
import io.github.signalbot.application.backtest.rules.PullbackRule;
import io.github.signalbot.application.backtest.rules.RandomRule;
import io.github.signalbot.application.backtest.rules.ScreenPassRule;
import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BT-026, D-010 §3: no look-ahead anywhere in the engine. For each of R0…R4 on a seeded 5-symbol series (one symbol
 * splits 2:1, so the raw and adjusted series differ), nothing the {@link Simulation} decides or enters up to a day D
 * changes when every bar after D — adjusted and raw — is replaced by random bars (10 replacements, each with its own
 * D and seed); and {@link LookAheadCheck} passes for every rule on 20 random days.
 *
 * <p>"The same up to D" is checked three ways: (1) a run that ends on D gives the same result — closed trades, the
 * symbols still held, the account after every day and the skip counters — on the original and on the replaced
 * bars; (2) a run over the whole period gives, on both, the same account after every day up to D and the same
 * trades closed up to D; (3) the candidates the rule returned to the engine on every day up to D are the same.
 */
class EngineLookAheadTest {

    private static final List<String> SYMBOLS = List.of("AAA", "BBB", "CCC", "DDD", "EEE");
    private static final String SPLIT_SYMBOL = "CCC";
    private static final int SESSIONS = 260;
    private static final int SPLIT_SESSION = 150;
    /** First day decided on: R2 needs 100 sessions, R1 61. */
    private static final int START_SESSION = 110;
    private static final int REPLACEMENTS = 10;
    private static final int CHECK_DAYS = 20;
    private static final FeeFunction CENT_PER_SHARE = (qty, notional) -> qty.multiply(new BigDecimal("0.01"));

    private static final List<LocalDate> CALENDAR = weekdays(LocalDate.of(2024, 1, 1), SESSIONS);
    private static final Map<String, List<DailyBar>> ADJUSTED = new TreeMap<>();
    private static final Map<String, List<DailyBar>> RAW = new TreeMap<>();

    static {
        Random random = new Random(26);
        for (String symbol : SYMBOLS) {
            List<DailyBar> adjusted = walk(random, 20 + random.nextInt(60));
            ADJUSTED.put(symbol, adjusted);
            RAW.put(symbol, symbol.equals(SPLIT_SYMBOL) ? rawOfTwoForOneSplit(adjusted) : adjusted);
        }
    }

    @Test
    void r0RandomEntryHasNoLookAhead() {
        assertNoLookAhead(new RandomRule(7));
    }

    @Test
    void r1MomentumHasNoLookAhead() {
        assertNoLookAhead(new MomentumRule());
    }

    @Test
    void r2PullbackHasNoLookAhead() {
        assertNoLookAhead(new PullbackRule());
    }

    @Test
    void r3ScreenPassHasNoLookAhead() {
        assertNoLookAhead(new ScreenPassRule(new BigDecimal("1000")));
    }

    @Test
    void r4InsiderClustersHaveNoLookAhead() {
        assertNoLookAhead(new InsiderClusterRule(filings()));
    }

    private static void assertNoLookAhead(EntryRule rule) {
        LocalDate start = CALENDAR.get(START_SESSION);
        LocalDate end = CALENDAR.get(SESSIONS - 1);
        Random draws = new Random(2026);

        Recording full = new Recording(rule);
        Simulation.Result original = simulate(full, ADJUSTED, RAW, start, end);
        int entriesUpToSomeD = 0;
        for (int k = 0; k < REPLACEMENTS; k++) {
            LocalDate d = CALENDAR.get(START_SESSION + 20 + draws.nextInt(SESSIONS - START_SESSION - 40));
            long seed = 1_000L + k;
            Map<String, List<DailyBar>> adjusted = new TreeMap<>();
            Map<String, List<DailyBar>> raw = new TreeMap<>();
            Random future = new Random(seed);
            for (String symbol : SYMBOLS) {
                List<DailyBar> randomAdjusted = replacedAfter(ADJUSTED.get(symbol), d, future);
                adjusted.put(symbol, randomAdjusted);
                raw.put(symbol, rawAfter(RAW.get(symbol), ADJUSTED.get(symbol), randomAdjusted, d));
            }
            String where = "rule " + rule.id() + ", D " + d + ", replacement seed " + seed;

            // (1) a run that ends on D: the whole result is the same
            Simulation.Result untilD = simulate(rule, ADJUSTED, RAW, start, d);
            assertEquals(untilD, simulate(rule, adjusted, raw, start, d), where + ": run ending on D");
            entriesUpToSomeD += untilD.trades().size() + untilD.openAtEnd().size();

            // (2) a run over the whole period: the same up to D
            Recording replacedRun = new Recording(rule);
            Simulation.Result replaced = simulate(replacedRun, adjusted, raw, start, end);
            assertEquals(daysUpTo(original, d), daysUpTo(replaced, d), where + ": account after each day up to D");
            assertEquals(closedUpTo(original, d), closedUpTo(replaced, d), where + ": trades closed up to D");

            // (3) what the rule told the engine on every day up to D
            assertEquals(full.upTo(d), replacedRun.upTo(d), where + ": candidates up to D");
        }
        assertTrue(entriesUpToSomeD > 0, "rule " + rule.id() + " entered nothing up to any D: the test is vacuous");

        Random days = new Random(7_026);
        for (int i = 0; i < CHECK_DAYS; i++) {
            LocalDate day = CALENDAR.get(START_SESSION + days.nextInt(SESSIONS - START_SESSION - 1));
            LookAheadCheck.assertNoLookAhead(rule, modifiable(ADJUSTED), modifiable(RAW), day, 5_000L + i);
        }
    }

    private static Simulation.Result simulate(EntryRule rule, Map<String, List<DailyBar>> adjusted,
                                              Map<String, List<DailyBar>> raw, LocalDate start, LocalDate end) {
        List<ListedUniverse.Listing> listings = SYMBOLS.stream()
                .map(symbol -> new ListedUniverse.Listing(symbol, CALENDAR.get(0), null))
                .toList();
        SimulationConfig config = SimulationConfig.builder(new BigDecimal("100000"), CENT_PER_SHARE).build();
        return new Simulation(config).run(rule, new ListedUniverse(listings), adjusted, raw, start, end);
    }

    private static List<Simulation.Day> daysUpTo(Simulation.Result result, LocalDate d) {
        return result.days().stream().filter(day -> !day.day().isAfter(d)).toList();
    }

    private static List<BacktestTrade> closedUpTo(Simulation.Result result, LocalDate d) {
        return result.trades().stream().filter(t -> !t.exitDay().isAfter(d)).toList();
    }

    /** Passes every call on to the rule and keeps, per day, the candidates it returned. */
    private static final class Recording implements EntryRule {
        private final EntryRule rule;
        private final Map<LocalDate, List<List<Candidate>>> calls = new TreeMap<>();

        Recording(EntryRule rule) {
            this.rule = rule;
        }

        @Override
        public String id() {
            return rule.id();
        }

        @Override
        public Map<String, String> parameters() {
            return rule.parameters();
        }

        @Override
        public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
            List<Candidate> candidates = rule.rank(day, inputs);
            calls.computeIfAbsent(day, k -> new ArrayList<>()).add(List.copyOf(candidates));
            return candidates;
        }

        Map<LocalDate, List<List<Candidate>>> upTo(LocalDate d) {
            return new TreeMap<>(((TreeMap<LocalDate, List<List<Candidate>>>) calls).headMap(d, true));
        }
    }

    // ---- the seeded series ----

    private static List<LocalDate> weekdays(LocalDate first, int count) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate day = first; out.size() < count; day = day.plusDays(1)) {
            if (day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                out.add(day);
            }
        }
        return List.copyOf(out);
    }

    /** A random walk with a slight upward drift, daily ranges near 3 % and 6–12 M shares a day. */
    private static List<DailyBar> walk(Random random, double startPrice) {
        List<DailyBar> bars = new ArrayList<>();
        double close = startPrice;
        for (LocalDate day : CALENDAR) {
            double open = close * (1 + random.nextGaussian() * 0.004);
            close = open * (1 + 0.0008 + random.nextGaussian() * 0.012);
            BigDecimal o = price(open);
            BigDecimal c = price(close);
            BigDecimal high = o.max(c).add(price(Math.abs(random.nextGaussian()) * 0.008 * close + 0.01));
            BigDecimal low = o.min(c).subtract(price(Math.abs(random.nextGaussian()) * 0.008 * close + 0.01))
                    .max(new BigDecimal("0.01"));
            bars.add(new DailyBar(day, o, high, low, c, 6_000_000 + random.nextInt(6_000_000)));
        }
        return bars;
    }

    /** Before {@link #SPLIT_SESSION} the raw prices are twice the adjusted and the raw volume half of it. */
    private static List<DailyBar> rawOfTwoForOneSplit(List<DailyBar> adjusted) {
        List<DailyBar> raw = new ArrayList<>();
        BigDecimal two = BigDecimal.valueOf(2);
        for (int i = 0; i < adjusted.size(); i++) {
            DailyBar a = adjusted.get(i);
            raw.add(i >= SPLIT_SESSION ? a : new DailyBar(a.date(), a.open().multiply(two), a.high().multiply(two),
                    a.low().multiply(two), a.close().multiply(two), a.volume() / 2));
        }
        return raw;
    }

    private static BigDecimal price(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    /** Per symbol, three owners buying in the open market on three sessions in a row, every 25 sessions. */
    private static List<FiledTransaction> filings() {
        List<FiledTransaction> out = new ArrayList<>();
        for (int s = 0; s < SYMBOLS.size(); s++) {
            String symbol = SYMBOLS.get(s);
            String cik = "000000000" + s;
            for (int first = 5 + 4 * s; first + 3 < SESSIONS; first += 25) {
                for (int owner = 0; owner < 3; owner++) {
                    LocalDate traded = CALENDAR.get(first + owner);
                    String ownerCik = "9" + s + owner;
                    InsiderTransaction tx = new InsiderTransaction("acc-" + symbol + "-" + traded + "-" + owner, cik,
                            symbol, ownerCik, "Owner " + ownerCik, Set.of(InsiderRole.DIRECTOR), null, traded, "P",
                            BigDecimal.valueOf(1_000L * (owner + 1 + s)), new BigDecimal("50"), 'A',
                            new BigDecimal("10000"), true, false);
                    out.add(new FiledTransaction(traded.plusDays(2), tx));
                }
            }
        }
        return out;
    }

    // ---- the replacement ----

    private static List<DailyBar> replacedAfter(List<DailyBar> bars, LocalDate d, Random random) {
        List<DailyBar> out = new ArrayList<>(bars.size());
        for (DailyBar bar : bars) {
            out.add(bar.date().isAfter(d) ? randomBar(bar.date(), random) : bar);
        }
        return out;
    }

    /**
     * The raw bars up to D as they were, after D the random adjusted bars on the raw scale of D (no split after D).
     * Raw and adjusted are not drawn independently here, unlike {@link LookAheadCheck}: the simulation converts
     * shares between them, and an independent raw series would be a random split every day (see the tech-debt
     * note of BT-026).
     */
    private static List<DailyBar> rawAfter(List<DailyBar> raw, List<DailyBar> original, List<DailyBar> adjusted,
                                           LocalDate d) {
        int factor = 1;
        for (int i = 0; i < raw.size() && !raw.get(i).date().isAfter(d); i++) {
            factor = raw.get(i).close().divide(original.get(i).close(), 0, RoundingMode.HALF_UP)
                    .intValueExact();
        }
        BigDecimal times = BigDecimal.valueOf(factor);
        List<DailyBar> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            DailyBar r = raw.get(i);
            DailyBar a = adjusted.get(i);
            out.add(!r.date().isAfter(d) ? r : new DailyBar(a.date(), a.open().multiply(times),
                    a.high().multiply(times), a.low().multiply(times), a.close().multiply(times),
                    a.volume() / factor));
        }
        return out;
    }

    /** A valid bar with prices in [1.00, 1100.00] and a random volume. */
    private static DailyBar randomBar(LocalDate date, Random random) {
        long lowCents = 100 + random.nextInt(100_000);
        long highCents = lowCents + random.nextInt(10_000);
        long openCents = lowCents + (long) (random.nextDouble() * (highCents - lowCents));
        long closeCents = lowCents + (long) (random.nextDouble() * (highCents - lowCents));
        return new DailyBar(date, BigDecimal.valueOf(openCents, 2), BigDecimal.valueOf(highCents, 2),
                BigDecimal.valueOf(lowCents, 2), BigDecimal.valueOf(closeCents, 2), random.nextInt(100_000_000));
    }

    private static Map<String, List<DailyBar>> modifiable(Map<String, List<DailyBar>> series) {
        Map<String, List<DailyBar>> out = new TreeMap<>();
        series.forEach((symbol, bars) -> out.put(symbol, new ArrayList<>(bars)));
        return out;
    }
}
