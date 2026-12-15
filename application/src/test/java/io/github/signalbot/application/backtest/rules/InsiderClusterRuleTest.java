package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.LookAheadCheck;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-009: R4, insider purchase clusters known on the filing date (D-010 §7). */
class InsiderClusterRuleTest {

    private static final LocalDate MON = LocalDate.of(2025, 3, 3); // a Monday

    private static LocalDate d(int offset) {
        return MON.plusDays(offset);
    }

    private static InsiderTransaction tx(String issuer, String ticker, String owner, LocalDate date, String code,
                                         String shares, String price) {
        return new InsiderTransaction("acc-" + owner + "-" + date + "-" + code, issuer, ticker, owner, "Owner " + owner,
                Set.of(InsiderRole.DIRECTOR), null, date, code, new BigDecimal(shares), new BigDecimal(price),
                code.equals("S") ? 'D' : 'A', new BigDecimal("1000"), true, false);
    }

    private static FiledTransaction buy(LocalDate filed, String issuer, String ticker, String owner, LocalDate date,
                                        String shares, String price) {
        return new FiledTransaction(filed, tx(issuer, ticker, owner, date, "P", shares, price));
    }

    /** Weekday bars from four weeks before MON to four weeks after; modifiable. */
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

    private static Map<String, List<DailyBar>> bars(String... symbols) {
        Map<String, List<DailyBar>> out = new TreeMap<>();
        for (String s : symbols) {
            out.put(s, sessions());
        }
        return out;
    }

    private static Map<String, List<DailyBar>> copy(Map<String, List<DailyBar>> bars) {
        Map<String, List<DailyBar>> out = new TreeMap<>();
        bars.forEach((s, b) -> out.put(s, new ArrayList<>(b)));
        return out;
    }

    private static Map<String, RuleInput> inputs(Map<String, List<DailyBar>> bars, LocalDate day) {
        Map<String, RuleInput> out = new TreeMap<>();
        bars.forEach((s, b) -> out.put(s, new RuleInput(new PointInTimeBars(b).view(day),
                new PointInTimeBars(b).view(day))));
        return out;
    }

    private static List<Candidate> rank(List<FiledTransaction> filings, Map<String, List<DailyBar>> bars,
                                        LocalDate day) {
        return new InsiderClusterRule(filings).rank(day, inputs(bars, day));
    }

    private static List<String> symbols(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::symbol).toList();
    }

    /** Three owners buy on Mon, Wed, Fri; the filings come Tue, Thu and — late — the next Wednesday. */
    private static List<FiledTransaction> lateThird() {
        return List.of(
                buy(d(1), "0001", "AAA", "A", d(0), "100", "10"),
                buy(d(3), "0001", "AAA", "B", d(2), "200", "10"),
                buy(d(9), "0001", "AAA", "C", d(4), "300", "10"));
    }

    @Test
    void candidateOnTheFilingDateOfTheThirdOwnerNotOnItsTransactionDate() {
        Map<String, List<DailyBar>> bars = bars("AAA");
        assertEquals(List.of(), rank(lateThird(), bars, d(4)), "third transaction date, not yet filed");
        assertEquals(List.of(), rank(lateThird(), bars, d(8)), "the day before the third filing");
        List<Candidate> onFiling = rank(lateThird(), bars, d(9));
        assertEquals(List.of("AAA"), symbols(onFiling));
        assertEquals(0, new BigDecimal("6000").compareTo(onFiling.get(0).score()), "total USD");
    }

    @Test
    void aFilingDatedAfterTheDayIsNeverSeen() {
        Map<String, List<DailyBar>> bars = bars("AAA");
        for (int offset = 0; offset < 9; offset++) {
            if (d(offset).getDayOfWeek().getValue() <= 5) {
                assertEquals(List.of(), rank(lateThird(), bars, d(offset)), "day " + d(offset));
            }
        }
    }

    @Test
    void theSameClusterIsACandidateOnce() {
        List<FiledTransaction> filings = new ArrayList<>(lateThird());
        filings.add(buy(d(11), "0001", "AAA", "D", d(7), "400", "10")); // a fourth owner joins, filed Friday
        Map<String, List<DailyBar>> bars = bars("AAA");
        List<String> seen = new ArrayList<>();
        for (int offset = 0; offset < 21; offset++) {
            LocalDate day = d(offset);
            if (day.getDayOfWeek().getValue() <= 5 && !rank(filings, bars, day).isEmpty()) {
                seen.add(day.toString());
            }
        }
        assertEquals(List.of(d(9).toString()), seen);
    }

    @Test
    void aLateFilingThatMovesTheWindowDoesNotMakeItNewAgain() {
        List<FiledTransaction> filings = new ArrayList<>(lateThird());
        filings.add(buy(d(10), "0001", "AAA", "E", d(-1), "50", "10")); // earlier purchase, filed later
        assertEquals(List.of(), rank(filings, bars("AAA"), d(10)));
    }

    @Test
    void aLaterSeparateClusterIsACandidateAgain() {
        List<FiledTransaction> filings = new ArrayList<>(lateThird());
        filings.add(buy(d(15), "0001", "AAA", "A", d(14), "10", "10"));
        filings.add(buy(d(15), "0001", "AAA", "B", d(14), "10", "10"));
        filings.add(buy(d(16), "0001", "AAA", "C", d(15), "10", "10"));
        assertEquals(List.of("AAA"), symbols(rank(filings, bars("AAA"), d(16))));
        assertEquals(List.of(), rank(filings, bars("AAA"), d(17)));
    }

    @Test
    void threeFreshOwnersAreNewWhenALateFilingPullsAnOldPurchaseIntoTheirWindow() {
        List<FiledTransaction> filings = new ArrayList<>(List.of(
                buy(d(11), "0001", "AAA", "A", d(1), "100", "10"),
                buy(d(11), "0001", "AAA", "B", d(2), "100", "10"),
                buy(d(11), "0001", "AAA", "C", d(10), "100", "10"),
                buy(d(16), "0001", "AAA", "E", d(14), "100", "10"),
                buy(d(16), "0001", "AAA", "F", d(15), "100", "10"),
                buy(d(17), "0001", "AAA", "G", d(16), "100", "10"),
                buy(d(17), "0001", "AAA", "Z", d(-1), "100", "10"))); // late, before the old cluster
        Map<String, List<DailyBar>> bars = bars("AAA");
        List<String> seen = new ArrayList<>();
        for (int offset = 0; offset < 28; offset++) {
            LocalDate day = d(offset);
            if (day.getDayOfWeek().getValue() <= 5 && !rank(filings, bars, day).isEmpty()) {
                seen.add(day.toString());
            }
        }
        assertEquals(List.of(d(11).toString(), d(17).toString()), seen);
        assertEquals(0, new BigDecimal("3000").compareTo(rank(filings, bars, d(17)).get(0).score()),
                "the fresh purchases E, F, G; C was already in the d11 candidate");
    }

    @Test
    void threeFreshOwnersAreNewWhenALateFilingSplitsThemAcrossWindows() {
        List<FiledTransaction> filings = new ArrayList<>(List.of(
                buy(d(11), "0001", "AAA", "A", d(1), "100", "10"),
                buy(d(11), "0001", "AAA", "B", d(2), "100", "10"),
                buy(d(11), "0001", "AAA", "C", d(10), "100", "10"),
                buy(d(15), "0001", "AAA", "E", d(12), "100", "10"),
                buy(d(15), "0001", "AAA", "F", d(14), "100", "10"),
                buy(d(16), "0001", "AAA", "Z", d(0), "100", "10"), // late, before the old cluster
                buy(d(21), "0001", "AAA", "G", d(20), "100", "10")));
        Map<String, List<DailyBar>> bars = bars("AAA");
        List<String> seen = new ArrayList<>();
        for (int offset = 0; offset < 28; offset++) {
            LocalDate day = d(offset);
            if (day.getDayOfWeek().getValue() <= 5 && !rank(filings, bars, day).isEmpty()) {
                seen.add(day.toString());
            }
        }
        assertEquals(List.of(d(11).toString(), d(21).toString()), seen);
        Candidate fresh = rank(filings, bars, d(21)).get(0);
        assertEquals(0, new BigDecimal("3000").compareTo(fresh.score()), "E, F, G");
        assertTrue(fresh.reason().contains("from " + d(12) + " to " + d(20)), fresh.reason());
    }

    @Test
    void aFilingOnADayWithoutASessionIsSeenOnTheNextSession() {
        List<FiledTransaction> filings = List.of(
                buy(d(1), "0001", "AAA", "A", d(0), "100", "10"),
                buy(d(1), "0001", "AAA", "B", d(0), "100", "10"),
                buy(d(5), "0001", "AAA", "C", d(4), "100", "10")); // filed on Saturday
        assertEquals(List.of("AAA"), symbols(rank(filings, bars("AAA"), d(7))));
        assertEquals(List.of(), rank(filings, bars("AAA"), d(8)));
    }

    @Test
    void rankedByTotalUsdThenBySymbol() {
        List<FiledTransaction> filings = new ArrayList<>();
        String[][] issuers = {{"0001", "AAA", "10"}, {"0002", "BBB", "30"}, {"0003", "CCC", "10"}};
        for (String[] issuer : issuers) {
            for (String owner : List.of("A", "B", "C")) {
                filings.add(buy(d(2), issuer[0], issuer[1], owner, d(1), "100", issuer[2]));
            }
        }
        assertEquals(List.of("BBB", "AAA", "CCC"), symbols(rank(filings, bars("AAA", "BBB", "CCC"), d(2))));
    }

    @Test
    void onlyOpenMarketPurchasesCountAndTwoOwnersAreNotACluster() {
        List<FiledTransaction> filings = List.of(
                buy(d(1), "0001", "AAA", "A", d(0), "100", "10"),
                buy(d(1), "0001", "AAA", "B", d(0), "100", "10"),
                new FiledTransaction(d(1), tx("0001", "AAA", "C", d(0), "S", "100", "10")),
                new FiledTransaction(d(1), tx("0001", "AAA", "D", d(0), "A", "100", "10")));
        assertEquals(List.of(), rank(filings, bars("AAA"), d(1)));
    }

    @Test
    void theThirdOwnerOutsideTheTenDayWindowMakesNoCluster() {
        List<FiledTransaction> filings = List.of(
                buy(d(1), "0001", "AAA", "A", d(0), "100", "10"),
                buy(d(1), "0001", "AAA", "B", d(0), "100", "10"),
                buy(d(11), "0001", "AAA", "C", d(10), "100", "10")); // day 11 of a window that starts on day 1
        assertEquals(List.of(), rank(filings, bars("AAA"), d(11)));
    }

    @Test
    void aSymbolWithoutInputOrWithoutABarOnTheDayIsSkipped() {
        assertEquals(List.of(), rank(lateThird(), bars("ZZZ"), d(9)));
        Map<String, List<DailyBar>> gap = bars("AAA");
        gap.get("AAA").removeIf(b -> b.date().equals(d(9)));
        assertEquals(List.of(), rank(lateThird(), gap, d(9)));
    }

    @Test
    void theSymbolIsTheTickerOfTheLatestKnownFiling() {
        List<FiledTransaction> filings = List.of(
                buy(d(1), "0001", "OLD", "A", d(0), "100", "10"),
                buy(d(1), "0001", "OLD", "B", d(0), "100", "10"),
                buy(d(2), "0001", "NEW", "C", d(1), "100", "10"));
        assertEquals(List.of("NEW"), symbols(rank(filings, bars("OLD", "NEW"), d(2))));
    }

    @Test
    void noLookAheadInItsBarInputs() {
        List<FiledTransaction> filings = new ArrayList<>(lateThird());
        filings.add(buy(d(16), "0002", "BBB", "A", d(14), "10", "10"));
        filings.add(buy(d(16), "0002", "BBB", "B", d(14), "10", "10"));
        filings.add(buy(d(16), "0002", "BBB", "C", d(15), "10", "10"));
        InsiderClusterRule rule = new InsiderClusterRule(filings);
        Map<String, List<DailyBar>> adjusted = bars("AAA", "BBB");
        Map<String, List<DailyBar>> raw = copy(adjusted);
        for (LocalDate day : List.of(d(4), d(9), d(10), d(16))) {
            LookAheadCheck.assertNoLookAhead(rule, adjusted, raw, day, 7L);
        }
        assertTrue(!rule.rank(d(9), inputs(adjusted, d(9))).isEmpty(), "the check ran on a day with a candidate");
    }

    @Test
    void parametersAreTheStartingValues() {
        InsiderClusterRule rule = new InsiderClusterRule(List.of());
        assertEquals("R4", rule.id());
        assertEquals(Map.of("MIN_INSIDERS", "3", "WINDOW_DAYS", "10"), rule.parameters());
        assertEquals(List.of(), rule.rank(d(0), inputs(bars("AAA"), d(0))));
    }

    @Test
    void refusesNulls() {
        assertThrows(IllegalArgumentException.class, () -> new InsiderClusterRule(null));
        List<FiledTransaction> withNull = new ArrayList<>();
        withNull.add(null);
        assertThrows(IllegalArgumentException.class, () -> new InsiderClusterRule(withNull));
        InsiderTransaction t = tx("0001", "AAA", "A", d(0), "P", "1", "1");
        assertThrows(IllegalArgumentException.class, () -> new FiledTransaction(null, t));
        assertThrows(IllegalArgumentException.class, () -> new FiledTransaction(d(0), null));
    }
}
