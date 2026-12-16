package io.github.signalbot.application.backtest.rules;

import io.github.signalbot.application.backtest.Candidate;
import io.github.signalbot.application.backtest.EntryRule;
import io.github.signalbot.application.backtest.RuleInput;
import io.github.signalbot.application.insider.BuyCluster;
import io.github.signalbot.application.insider.InsiderBuys;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.InsiderTransaction;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * R4, insider purchase clusters (D-010 §7): at least {@link #MIN_INSIDERS} different owners buying one issuer's stock
 * in the open market within {@link #WINDOW_DAYS} calendar days, as {@link BuyCluster#find} defines it, known on the
 * <b>filing date</b>.
 *
 * <p>On day D the rule sees only the filings with {@code filed <= D}. Whether a cluster is new is decided by
 * replaying the issuer's filings one filing date at a time: on each filing date the issuer's open-market purchases
 * known then, minus every purchase already in a cluster found on an earlier filing date ("used"), go through
 * {@link BuyCluster#find}, and every cluster it finds uses its purchases. A cluster is a candidate on D when it was
 * found on a filing date after the symbol's previous session (the bar before D in its adjusted series; with no
 * earlier bar, D − 1) and not after D. So the same purchases are in a candidate once: a fourth owner joining, or a
 * late filing moving the window, leaves fewer than {@link #MIN_INSIDERS} fresh owners, while three owners whose
 * purchases were in no candidate become one however {@link BuyCluster#find}'s greedy windows would re-cut the old
 * purchases around them. A filing on a day without a session is seen on the next session. The candidate's total
 * and reason are those of the cluster of fresh purchases.
 *
 * <p>A candidate's symbol is the newest {@code issuerTicker} among the issuer's filings known on D that, trimmed and
 * upper-cased, has an input with a bar on D; an issuer with no such ticker is skipped. Candidates are ranked by the cluster's total in USD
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
        Map<String, List<FiledTransaction>> byIssuer = new LinkedHashMap<>();
        for (FiledTransaction f : filings) {
            if (f.filed().isAfter(day)) {
                break; // sorted by filing date
            }
            byIssuer.computeIfAbsent(f.tx().issuerCik(), k -> new ArrayList<>()).add(f);
        }
        Map<String, Candidate> bySymbol = new HashMap<>();
        for (List<FiledTransaction> issuerFilings : byIssuer.values()) {
            String symbol = symbolOf(issuerFilings, day, inputs);
            if (symbol == null) {
                continue; // no ticker of the issuer has an input with a session on D
            }
            List<DailyBar> bars = inputs.get(symbol).adjusted().bars();
            LocalDate previous = bars.size() > 1 ? bars.get(bars.size() - 2).date() : day.minusDays(1);
            if (!issuerFilings.get(issuerFilings.size() - 1).filed().isAfter(previous)) {
                continue; // nothing filed since the previous session: nothing can be new
            }
            for (BuyCluster cluster : newClusters(issuerFilings, previous)) {
                Candidate candidate = new Candidate(symbol, cluster.totalUsd(), cluster.owners().size()
                        + " insiders bought " + cluster.totalUsd().toPlainString() + " USD from "
                        + cluster.firstDate() + " to " + cluster.lastDate() + ", known on " + day);
                bySymbol.merge(symbol, candidate, (a, b) -> a.score().compareTo(b.score()) >= 0 ? a : b);
            }
        }
        List<Candidate> out = new ArrayList<>(bySymbol.values());
        out.sort(Comparator.comparing(Candidate::score).reversed().thenComparing(Candidate::symbol));
        return List.copyOf(out);
    }

    /**
     * The symbol of an issuer on D: walking the issuer's known filings from the newest to the oldest, the first
     * {@code issuerTicker}, trimmed and upper-cased, that has an input whose adjusted bars end on D; null if none.
     * Filers type the ticker by hand, so the latest filing's raw ticker may be lower case, padded or {@code NONE}.
     */
    private static String symbolOf(List<FiledTransaction> issuerFilings, LocalDate day,
                                   Map<String, RuleInput> inputs) {
        for (int i = issuerFilings.size() - 1; i >= 0; i--) {
            String symbol = issuerFilings.get(i).tx().issuerTicker().trim().toUpperCase(Locale.ROOT);
            RuleInput input = inputs.get(symbol);
            if (input == null) {
                continue;
            }
            List<DailyBar> bars = input.adjusted().bars();
            if (!bars.isEmpty() && bars.get(bars.size() - 1).date().equals(day)) {
                return symbol;
            }
        }
        return null;
    }

    /**
     * Replays one issuer's filings day by filing day and returns the clusters that became known after
     * {@code previous}. On each filing date the issuer's purchases known then, minus every purchase already in a
     * cluster found on an earlier filing date, go through {@link BuyCluster#find}; each cluster found takes its
     * purchases out of later days' input. A purchase is identified by {@link InsiderBuys.Key}, so a Form 4/A that
     * restates a used purchase is used too.
     *
     * @param issuerFilings the issuer's filings with {@code filed <= D}, sorted by filing date
     */
    private static List<BuyCluster> newClusters(List<FiledTransaction> issuerFilings, LocalDate previous) {
        Set<InsiderBuys.Key> used = new HashSet<>(); // by amendment key: a Form 4/A restating a used purchase is used
        List<InsiderTransaction> known = new ArrayList<>();
        List<BuyCluster> out = new ArrayList<>();
        int i = 0;
        while (i < issuerFilings.size()) {
            LocalDate filed = issuerFilings.get(i).filed();
            while (i < issuerFilings.size() && issuerFilings.get(i).filed().equals(filed)) {
                known.add(issuerFilings.get(i).tx());
                i++;
            }
            List<InsiderTransaction> fresh = new ArrayList<>();
            for (InsiderTransaction t : InsiderBuys.openMarketPurchases(known)) {
                if (!used.contains(InsiderBuys.Key.of(t))) {
                    fresh.add(t);
                }
            }
            for (BuyCluster cluster : BuyCluster.find(fresh, MIN_INSIDERS, WINDOW_DAYS)) {
                for (InsiderTransaction t : purchasesOf(cluster, fresh)) {
                    used.add(InsiderBuys.Key.of(t));
                }
                if (filed.isAfter(previous)) {
                    out.add(cluster);
                }
            }
        }
        return out;
    }

    /**
     * A cluster's purchases: the purchases it was found among dated {@code firstDate..lastDate}.
     * {@link BuyCluster#find} puts every purchase of its window in the cluster and starts the next window after it,
     * so this is exactly the window.
     */
    private static List<InsiderTransaction> purchasesOf(BuyCluster cluster, List<InsiderTransaction> purchases) {
        List<InsiderTransaction> out = new ArrayList<>();
        for (InsiderTransaction t : purchases) {
            if (!t.transactionDate().isBefore(cluster.firstDate())
                    && !t.transactionDate().isAfter(cluster.lastDate())) {
                out.add(t);
            }
        }
        return out;
    }
}
