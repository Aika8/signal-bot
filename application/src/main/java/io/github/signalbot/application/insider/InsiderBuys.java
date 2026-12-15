package io.github.signalbot.application.insider;

import io.github.signalbot.domain.model.InsiderTransaction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Picks the open-market purchases out of insider transactions. Pure: no I/O, no clock.
 *
 * <p>Form 4 transaction codes: {@code P} open-market or private purchase, {@code S} sale, {@code A} grant,
 * {@code M} option exercise, {@code F} tax withholding, {@code G} gift. Only {@code P} counts as a buy here.
 */
public final class InsiderBuys {

    /** The only Form 4 code that counts as a buy. */
    static final String PURCHASE_CODE = "P";

    private InsiderBuys() {
    }

    /**
     * Returns the open-market purchases, in input order.
     *
     * <p>First, amendments are applied: a transaction from an amended filing replaces every original transaction
     * with the same issuer, owner, transaction date and number of shares (compared by value, so {@code 100} equals
     * {@code 100.00}). Amendments are grouped per key by their amended filing (accession number): the group of the
     * filing of the last amendment with that key, in list order, replaces every transaction with that key and takes
     * the place of the first of them, keeping its own order. So one Form 4/A that restates N same-key lots gives N
     * rows, and of two Form 4/A filings for one key only the later one counts. Then only transactions with code {@code P}, {@code acquiredDisposed == 'A'},
     * a positive price per share and a positive number of shares stay.
     *
     * @param transactions the transactions; not null and without null elements
     * @return a new list of the purchases
     * @throws IllegalArgumentException if {@code transactions} is null or contains null
     */
    public static List<InsiderTransaction> openMarketPurchases(List<InsiderTransaction> transactions) {
        if (transactions == null) {
            throw new IllegalArgumentException("transactions is null");
        }
        Map<Key, String> lastAmendingFiling = new HashMap<>();
        for (InsiderTransaction t : transactions) {
            if (t == null) {
                throw new IllegalArgumentException("transactions contains null");
            }
            if (t.amendment()) {
                lastAmendingFiling.put(Key.of(t), t.accessionNumber());
            }
        }
        Map<Key, List<InsiderTransaction>> amendmentGroup = new HashMap<>();
        for (InsiderTransaction t : transactions) {
            Key key = Key.of(t);
            if (t.amendment() && t.accessionNumber().equals(lastAmendingFiling.get(key))) {
                amendmentGroup.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
            }
        }
        List<InsiderTransaction> applied = new ArrayList<>();
        Set<Key> placed = new HashSet<>();
        for (InsiderTransaction t : transactions) {
            Key key = Key.of(t);
            List<InsiderTransaction> group = amendmentGroup.get(key);
            if (group == null) {
                applied.add(t);
            } else if (placed.add(key)) {
                applied.addAll(group);
            }
        }
        List<InsiderTransaction> purchases = new ArrayList<>();
        for (InsiderTransaction t : applied) {
            if (isOpenMarketPurchase(t)) {
                purchases.add(t);
            }
        }
        return purchases;
    }

    /**
     * Value of a transaction in USD: shares × price per share.
     *
     * @throws IllegalArgumentException if {@code transaction} is null or has no price per share
     */
    public static BigDecimal valueUsd(InsiderTransaction transaction) {
        if (transaction == null) {
            throw new IllegalArgumentException("transaction is null");
        }
        if (transaction.pricePerShare() == null) {
            throw new IllegalArgumentException("transaction has no price per share: "
                    + transaction.accessionNumber());
        }
        return transaction.shares().multiply(transaction.pricePerShare());
    }

    private static boolean isOpenMarketPurchase(InsiderTransaction t) {
        return PURCHASE_CODE.equals(t.transactionCode())
                && t.acquiredDisposed() == 'A'
                && t.pricePerShare() != null && t.pricePerShare().signum() > 0
                && t.shares().signum() > 0;
    }

    /**
     * Identity of a reported transaction across an original filing and its amendment; shares without scale. Public so
     * that other code can say "this purchase restates that one" with the same rule ({@code InsiderClusterRule}).
     */
    public record Key(String issuerCik, String ownerCik, LocalDate date, BigDecimal shares) {

        /** The key of {@code t}. */
        public static Key of(InsiderTransaction t) {
            return new Key(t.issuerCik(), t.ownerCik(), t.transactionDate(), t.shares().stripTrailingZeros());
        }
    }
}
