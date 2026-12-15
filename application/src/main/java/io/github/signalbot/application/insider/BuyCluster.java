package io.github.signalbot.application.insider;

import io.github.signalbot.domain.model.InsiderTransaction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A cluster of insider buys: at least {@code minInsiders} different owners buying one issuer's stock in the open
 * market within a window of {@code windowDays} calendar days. Pure: no I/O, no clock.
 *
 * <p>The parameters belong to the rule that uses the cluster (R4, D-010 §7): this class has no defaults.
 *
 * @param issuerCik  the issuer's CIK
 * @param owners     the different owner CIKs in the cluster, in order of their first purchase (unmodifiable)
 * @param totalUsd   the sum of {@link InsiderBuys#valueUsd} over every purchase in the cluster
 * @param firstDate  the transaction date of the first purchase in the cluster
 * @param lastDate   the transaction date of the last purchase in the cluster
 */
public record BuyCluster(
        String issuerCik,
        List<String> owners,
        BigDecimal totalUsd,
        LocalDate firstDate,
        LocalDate lastDate
) {

    public BuyCluster {
        if (issuerCik == null || owners == null || totalUsd == null || firstDate == null || lastDate == null) {
            throw new IllegalArgumentException("a field of BuyCluster is null");
        }
        owners = List.copyOf(owners);
    }

    /**
     * Finds the clusters among insider transactions.
     *
     * <p>The transactions are first reduced to open-market purchases by {@link InsiderBuys#openMarketPurchases}
     * and grouped by issuer CIK. Per issuer, in order of transaction date: a window starts at a purchase and covers
     * {@code windowDays} calendar days, both ends inclusive ({@code [start, start + windowDays - 1]}). If the
     * purchases in it come from at least {@code minInsiders} different owners, they form a cluster and the next
     * window starts at the first purchase after this window; otherwise the next window starts at the next purchase
     * with a later date. A cluster covers every purchase in its window, so the same owner buying twice counts once
     * among the owners and twice in the total.
     *
     * @param transactions the transactions; not null and without null elements
     * @param minInsiders  the least number of different owners that make a cluster; at least 1
     * @param windowDays   the length of a window in calendar days; at least 1
     * @return the clusters, grouped by issuer in order of first appearance, each issuer's clusters by date
     * @throws IllegalArgumentException if {@code transactions} is null or contains null, or a parameter is below 1
     */
    public static List<BuyCluster> find(List<InsiderTransaction> transactions, int minInsiders, int windowDays) {
        if (minInsiders < 1) {
            throw new IllegalArgumentException("minInsiders must be at least 1, was " + minInsiders);
        }
        if (windowDays < 1) {
            throw new IllegalArgumentException("windowDays must be at least 1, was " + windowDays);
        }
        Map<String, List<InsiderTransaction>> byIssuer = new LinkedHashMap<>();
        for (InsiderTransaction t : InsiderBuys.openMarketPurchases(transactions)) {
            byIssuer.computeIfAbsent(t.issuerCik(), k -> new ArrayList<>()).add(t);
        }
        List<BuyCluster> clusters = new ArrayList<>();
        for (Map.Entry<String, List<InsiderTransaction>> e : byIssuer.entrySet()) {
            clusters.addAll(findForIssuer(e.getKey(), e.getValue(), minInsiders, windowDays));
        }
        return clusters;
    }

    private static List<BuyCluster> findForIssuer(String issuerCik, List<InsiderTransaction> purchases,
                                                  int minInsiders, int windowDays) {
        List<InsiderTransaction> sorted = new ArrayList<>(purchases);
        sorted.sort(Comparator.comparing(InsiderTransaction::transactionDate)); // stable: ties keep input order
        List<BuyCluster> clusters = new ArrayList<>();
        int start = 0;
        while (start < sorted.size()) {
            LocalDate windowStart = sorted.get(start).transactionDate();
            LocalDate windowEnd = windowStart.plusDays(windowDays - 1L);
            int end = start;
            while (end < sorted.size() && !sorted.get(end).transactionDate().isAfter(windowEnd)) {
                end++;
            }
            List<InsiderTransaction> window = sorted.subList(start, end);
            Set<String> owners = new LinkedHashSet<>();
            for (InsiderTransaction t : window) {
                owners.add(t.ownerCik());
            }
            if (owners.size() >= minInsiders) {
                BigDecimal total = BigDecimal.ZERO;
                for (InsiderTransaction t : window) {
                    total = total.add(InsiderBuys.valueUsd(t));
                }
                clusters.add(new BuyCluster(issuerCik, List.copyOf(owners), total, windowStart,
                        window.get(window.size() - 1).transactionDate()));
                start = end;
            } else {
                int next = start + 1;
                while (next < sorted.size() && sorted.get(next).transactionDate().equals(windowStart)) {
                    next++;
                }
                start = next;
            }
        }
        return clusters;
    }
}
