package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** AUTO-20261215-11: R4 normalises hand-typed tickers and falls back to an older filing's ticker. */
class InsiderClusterRuleTickerTest {

    private static final LocalDate MON = LocalDate.of(2025, 3, 3); // a Monday

    private static LocalDate d(int offset) {
        return MON.plusDays(offset);
    }

    private static FiledTransaction buy(LocalDate filed, String ticker, String owner, LocalDate date, String shares) {
        InsiderTransaction tx = new InsiderTransaction("acc-" + owner + "-" + date, "0001", ticker, owner,
                "Owner " + owner, Set.of(InsiderRole.DIRECTOR), null, date, "P", new BigDecimal(shares),
                new BigDecimal("10"), 'A', new BigDecimal("1000"), true, false);
        return new FiledTransaction(filed, tx);
    }

    /** Owners A, B, C buy Mon, Wed, Fri; filed Tue, Thu and the next Wednesday with the given tickers. */
    private static List<FiledTransaction> cluster(String first, String second, String third) {
        return List.of(
                buy(d(1), first, "A", d(0), "100"),
                buy(d(3), second, "B", d(2), "200"),
                buy(d(9), third, "C", d(4), "300"));
    }

    private static List<DailyBar> sessions() {
        List<DailyBar> bars = new ArrayList<>();
        for (LocalDate date = MON.minusWeeks(4); date.isBefore(MON.plusWeeks(4)); date = date.plusDays(1)) {
            if (date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY) {
                BigDecimal p = new BigDecimal("50.00");
                bars.add(new DailyBar(date, p, p.add(BigDecimal.ONE), p.subtract(BigDecimal.ONE), p, 1_000_000));
            }
        }
        return bars;
    }

    private static Map<String, RuleInput> inputs(LocalDate day, String... symbols) {
        Map<String, RuleInput> out = new TreeMap<>();
        for (String s : symbols) {
            List<DailyBar> bars = sessions();
            out.put(s, new RuleInput(new PointInTimeBars(bars).view(day), new PointInTimeBars(bars).view(day)));
        }
        return out;
    }

    private static List<String> symbols(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::symbol).toList();
    }

    @Test
    void aLowerCasePaddedLatestTickerIsOfferedUpperCased() {
        List<Candidate> out = new InsiderClusterRule(cluster("AAA", "AAA", " aaa"))
                .rank(d(9), inputs(d(9), "AAA"));
        assertEquals(List.of("AAA"), symbols(out));
        assertEquals(0, new BigDecimal("6000").compareTo(out.get(0).score()), "total USD");
    }

    @Test
    void aLatestTickerWithoutAnInputFallsBackToAnOlderFilingsTicker() {
        List<Candidate> out = new InsiderClusterRule(cluster("AAA", "AAA", "NONE"))
                .rank(d(9), inputs(d(9), "AAA"));
        assertEquals(List.of("AAA"), symbols(out));
    }

    @Test
    void theNewestMatchingTickerWins() {
        List<Candidate> out = new InsiderClusterRule(cluster("OLD", "OLD", "new "))
                .rank(d(9), inputs(d(9), "OLD", "NEW"));
        assertEquals(List.of("NEW"), symbols(out));
    }

    @Test
    void aTickerWhoseBarsDoNotEndOnTheDayIsPassedOver() {
        Map<String, RuleInput> in = inputs(d(9), "AAA");
        in.put("NEW", new RuleInput(new PointInTimeBars(sessions()).view(d(8)),
                new PointInTimeBars(sessions()).view(d(8))));
        List<Candidate> out = new InsiderClusterRule(cluster("AAA", "AAA", "new")).rank(d(9), in);
        assertEquals(List.of("AAA"), symbols(out));
    }

    @Test
    void noTickerWithAnInputOffersNothing() {
        assertEquals(List.of(), new InsiderClusterRule(cluster("aaa", "AAA", "NONE")).rank(d(9), inputs(d(9), "BBB")));
    }
}
