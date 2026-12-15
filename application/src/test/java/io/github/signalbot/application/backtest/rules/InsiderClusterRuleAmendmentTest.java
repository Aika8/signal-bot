package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** AUTO-20261215-10: a Form 4/A restating purchases already in a cluster does not make R4 offer it again. */
class InsiderClusterRuleAmendmentTest {

    private static final LocalDate DAY0 = LocalDate.of(2025, 3, 3);
    private static final String ISSUER = "0001";
    private static final String SYMBOL = "AAA";

    private static LocalDate d(int offset) {
        return DAY0.plusDays(offset);
    }

    private static FiledTransaction purchase(int filed, String owner, int date, String shares, boolean amendment) {
        String accession = (amendment ? "acc-4A-" : "acc-4-") + owner + "-" + filed;
        return new FiledTransaction(d(filed), new InsiderTransaction(accession, ISSUER, SYMBOL, owner,
                "Owner " + owner, Set.of(InsiderRole.DIRECTOR), null, d(date), "P", new BigDecimal(shares),
                new BigDecimal("10"), 'A', new BigDecimal("1000"), true, amendment));
    }

    /** A, B, C buy on days 0, 2, 4, filed on days 1, 3, 5. */
    private static List<FiledTransaction> originals() {
        return new ArrayList<>(List.of(
                purchase(1, "A", 0, "100", false),
                purchase(3, "B", 2, "200", false),
                purchase(5, "C", 4, "300", false)));
    }

    /** A session on every calendar day from day −5 to day 45, so the filing days are all sessions. */
    private static List<DailyBar> bars() {
        List<DailyBar> out = new ArrayList<>();
        for (int i = -5; i <= 45; i++) {
            BigDecimal p = new BigDecimal("50.00");
            out.add(new DailyBar(d(i), p, p.add(BigDecimal.ONE), p.subtract(BigDecimal.ONE), p, 1_000_000));
        }
        return out;
    }

    private static List<Candidate> rank(List<FiledTransaction> filings, int day) {
        PointInTimeBars bars = new PointInTimeBars(bars());
        Map<String, RuleInput> inputs = Map.of(SYMBOL, new RuleInput(bars.view(d(day)), bars.view(d(day))));
        return new InsiderClusterRule(filings).rank(d(day), inputs);
    }

    private static List<Integer> candidateDays(List<FiledTransaction> filings) {
        List<Integer> out = new ArrayList<>();
        for (int day = 0; day <= 40; day++) {
            if (!rank(filings, day).isEmpty()) {
                out.add(day);
            }
        }
        return out;
    }

    @Test
    void theOriginalClusterIsACandidateOnTheThirdFilingDate() {
        List<Candidate> candidates = rank(originals(), 5);
        assertEquals(1, candidates.size());
        assertEquals(SYMBOL, candidates.get(0).symbol());
        assertEquals(0, new BigDecimal("6000").compareTo(candidates.get(0).score()), "total USD");
    }

    @Test
    void formFourAmendmentsRestatingAUsedClusterGiveNoSecondCandidate() {
        List<FiledTransaction> filings = originals();
        filings.add(purchase(20, "A", 0, "100", true));
        filings.add(purchase(20, "B", 2, "200", true));
        filings.add(purchase(20, "C", 4, "300", true));
        assertEquals(List.of(), rank(filings, 20));
        assertEquals(List.of(5), candidateDays(filings));
    }

    @Test
    void sharesAreComparedByValue() {
        List<FiledTransaction> filings = originals();
        filings.add(purchase(20, "A", 0, "100.00", true));
        filings.add(purchase(20, "B", 2, "200.0", true));
        filings.add(purchase(20, "C", 4, "300.000", true));
        assertEquals(List.of(5), candidateDays(filings));
    }

    @Test
    void aNewFourthOwnerWithTwoAmendmentsIsNotANewCluster() {
        List<FiledTransaction> filings = originals();
        filings.add(purchase(20, "D", 6, "400", false));
        filings.add(purchase(20, "A", 0, "100", true));
        filings.add(purchase(20, "B", 2, "200", true));
        assertEquals(List.of(), rank(filings, 20));
        assertEquals(List.of(5), candidateDays(filings));
    }

    @Test
    void threeFreshOwnersLaterStillGiveACandidate() {
        List<FiledTransaction> filings = originals();
        filings.add(purchase(20, "A", 0, "100", true));
        filings.add(purchase(20, "B", 2, "200", true));
        filings.add(purchase(20, "C", 4, "300", true));
        filings.add(purchase(31, "E", 30, "100", false));
        filings.add(purchase(33, "F", 32, "100", false));
        filings.add(purchase(35, "G", 34, "100", false));
        assertEquals(List.of(5, 35), candidateDays(filings));
        assertEquals(0, new BigDecimal("3000").compareTo(rank(filings, 35).get(0).score()), "total USD");
    }
}
