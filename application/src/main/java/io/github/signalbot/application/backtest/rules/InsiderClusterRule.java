package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.EntryRule;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.application.insider.BuyCluster;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.InsiderTransaction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * R4, insider purchase clusters (D-010 §7): at least {@link #MIN_INSIDERS} different owners buying one issuer's stock
 * in the open market within {@link #WINDOW_DAYS} calendar days, as {@link BuyCluster#find} defines it, known on the
 * <b>filing date</b>.
 *
 * <p>On day D the rule sees only the filings with {@code filed <= D}. A cluster is a candidate on D when it is found
 * among those filings but was not yet found among the filings known on the symbol's previous session (the bar before
 * D in its adjusted series; with no earlier bar, the filings filed before D). A cluster counts as already found when
 * a cluster of the same issuer found then shares a date with it ({@code firstDate..lastDate} ranges overlap): a
 * fourth owner joining, or a late filing moving the window, does not make it new again. So the same cluster is a
 * candidate once, on the session its last needed filing became known — a filing on a day without a session is seen
 * on the next session.
 *
 * <p>A candidate's symbol is the {@code issuerTicker} of the issuer's latest filing known on D; a symbol without an
 * input or without a bar on D is skipped. Candidates are ranked by the cluster's total in USD
 * ({@link BuyCluster#totalUsd}), best first, equal totals by symbol; two new clusters of one symbol on one day give
 * one candidate, the larger. The bars are read only for the session dates. The parameters are D-010's starting
 * values (D-005): they change only through a backtest.
 */
public final class InsiderClusterRule implements EntryRule {

    /** The rule's id in reports and on the command line. */
    public static final String ID = "R4";

    /** Least number of different owners that make a cluster (D-010 §7 starting value). */
    public static final int MIN_INSIDERS = 3;

    /** Length of a cluster's window in calendar days (D-010 §7 starting value). */
    public static final int WINDOW_DAYS = 10;

    private final List<FiledTransaction> filings;

    /**
     * @param filings every filed insider transaction the backtest may know, in any order; the rule picks the known
     *                ones per day
     * @throws IllegalArgumentException if {@code filings} is null or contains null
     */
    public InsiderClusterRule(List<FiledTransaction> filings) {
        if (filings == null) {
            throw new IllegalArgumentException("filings is null");
        }
        List<FiledTransaction> sorted = new ArrayList<>(filings.size());
        for (FiledTransaction f : filings) {
            if (f == null) {
                throw new IllegalArgumentException("filings contains null");
            }
            sorted.add(f);
        }
        sorted.sort(Comparator.comparing(FiledTransaction::filed)); // stable: one day keeps input order
        this.filings = List.copyOf(sorted);
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Map<String, String> parameters() {
        return Map.of(
                "MIN_INSIDERS", String.valueOf(MIN_INSIDERS),
                "WINDOW_DAYS", String.valueOf(WINDOW_DAYS));
    }

    @Override
    public List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs) {
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(inputs, "inputs");
        List<InsiderTransaction> known = knownOn(day);
        Map<String, String> tickerByIssuer = new HashMap<>();
        for (InsiderTransaction t : known) {
            tickerByIssuer.put(t.issuerCik(), t.issuerTicker()); // sorted by filing date: the latest wins
        }
        List<BuyCluster> clusters = BuyCluster.find(known, MIN_INSIDERS, WINDOW_DAYS);
        Map<LocalDate, List<BuyCluster>> earlierByDate = new HashMap<>();
        Map<String, Candidate> bySymbol = new HashMap<>();
        for (BuyCluster cluster : clusters) {
            String symbol = tickerByIssuer.get(cluster.issuerCik());
            RuleInput input = inputs.get(symbol);
            if (input == null) {
                continue;
            }
            List<DailyBar> bars = input.adjusted().bars();
            if (bars.isEmpty() || !bars.get(bars.size() - 1).date().equals(day)) {
                continue; // no session on D for this symbol
            }
            LocalDate previous = bars.size() > 1 ? bars.get(bars.size() - 2).date() : day.minusDays(1);
            List<BuyCluster> earlier = earlierByDate.computeIfAbsent(previous,
                    p -> BuyCluster.find(knownOn(p), MIN_INSIDERS, WINDOW_DAYS));
            if (earlier.stream().anyMatch(e -> sameCluster(e, cluster))) {
                continue; // found before: a candidate once
            }
            Candidate candidate = new Candidate(symbol, cluster.totalUsd(), cluster.owners().size()
                    + " insiders bought " + cluster.totalUsd().toPlainString() + " USD from " + cluster.firstDate()
                    + " to " + cluster.lastDate() + ", known on " + day);
            bySymbol.merge(symbol, candidate, (a, b) -> a.score().compareTo(b.score()) >= 0 ? a : b);
        }
        List<Candidate> out = new ArrayList<>(bySymbol.values());
        out.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
        return List.copyOf(out);
    }

    private List<InsiderTransaction> knownOn(LocalDate day) {
        List<InsiderTransaction> known = new ArrayList<>();
        for (FiledTransaction f : filings) {
            if (f.filed().isAfter(day)) {
                break;
            }
            known.add(f.tx());
        }
        return known;
    }

    private static boolean sameCluster(BuyCluster a, BuyCluster b) {
        return a.issuerCik().equals(b.issuerCik())
                && !a.firstDate().isAfter(b.lastDate())
                && !b.firstDate().isAfter(a.lastDate());
    }
}
