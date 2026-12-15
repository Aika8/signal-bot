package io.github.signalbot.application.insider;

import io.github.signalbot.domain.model.InsiderTransaction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One line of text that summarises a ticker's recent insider purchases, for a future Claude prompt. Pure: no I/O,
 * no clock. Context only, never a trading signal; it is not wired into the prompt (DECISIONS.md, "Questions of
 * 2026-11-26": the line stays in the lab until H-001 is measured).
 *
 * <p>The caller passes the transactions on the Form 4 filings of one ticker filed in the last
 * {@value #WINDOW_DAYS} days (e.g. from {@code InsiderFilings.transactionsFiledBetween}) and the filing date of
 * each of those filings by accession number ({@code InsiderTransaction} carries no filing date). This class does not
 * filter by date; the window in the text is the caller's fetch.
 */
public final class InsiderContextLine {

    /** The filing-date window the line describes, in days. */
    public static final int WINDOW_DAYS = 30;

    static final String PREFIX = "Insider buys (SEC Form 4, last " + WINDOW_DAYS + " days): ";
    static final String NOTE = "context only, not a signal";

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    private InsiderContextLine() {
    }

    /**
     * Renders the line.
     *
     * <p>The transactions are reduced to open-market purchases by {@link InsiderBuys#openMarketPurchases}
     * (amendments applied). No purchase gives {@code Insider buys (SEC Form 4, last 30 days): none filed}.
     * Otherwise the line gives the number of different owners (by CIK), the total of {@link InsiderBuys#valueUsd}
     * rounded half-up to whole thousands of USD, the latest transaction date and the latest filing date among the
     * purchases, and the note {@value #NOTE}, e.g.
     * {@code Insider buys (SEC Form 4, last 30 days): 3 owners, total $1,235,000, last transaction 2026-12-03,
     * last filed 2026-12-05 (context only, not a signal)}.
     *
     * @param transactions          the transactions of one issuer; not null and without null elements
     * @param filingDateByAccession the filing date of each filing, by accession number; not null
     * @return the line, without a line break
     * @throws IllegalArgumentException if an argument is null, {@code transactions} contains null or more than one
     *                                  issuer CIK, or a purchase's accession number has no filing date
     */
    public static String render(List<InsiderTransaction> transactions, Map<String, LocalDate> filingDateByAccession) {
        if (filingDateByAccession == null) {
            throw new IllegalArgumentException("filingDateByAccession is null");
        }
        List<InsiderTransaction> purchases = InsiderBuys.openMarketPurchases(transactions);
        String issuerCik = null;
        for (InsiderTransaction t : transactions) {
            if (issuerCik == null) {
                issuerCik = t.issuerCik();
            } else if (!issuerCik.equals(t.issuerCik())) {
                throw new IllegalArgumentException("transactions of more than one issuer: "
                        + issuerCik + ", " + t.issuerCik());
            }
        }
        if (purchases.isEmpty()) {
            return PREFIX + "none filed";
        }
        Set<String> owners = new LinkedHashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        LocalDate lastTransaction = null;
        LocalDate lastFiled = null;
        for (InsiderTransaction t : purchases) {
            LocalDate filed = filingDateByAccession.get(t.accessionNumber());
            if (filed == null) {
                throw new IllegalArgumentException("no filing date for accession " + t.accessionNumber());
            }
            owners.add(t.ownerCik());
            total = total.add(InsiderBuys.valueUsd(t));
            lastTransaction = later(lastTransaction, t.transactionDate());
            lastFiled = later(lastFiled, filed);
        }
        BigDecimal roundedTotal = total.divide(THOUSAND, 0, RoundingMode.HALF_UP).multiply(THOUSAND);
        return PREFIX
                + owners.size() + (owners.size() == 1 ? " owner" : " owners")
                + ", total $" + String.format(Locale.ROOT, "%,d", roundedTotal.toBigIntegerExact())
                + ", last transaction " + lastTransaction
                + ", last filed " + lastFiled
                + " (" + NOTE + ")";
    }

    private static LocalDate later(LocalDate current, LocalDate candidate) {
        return current == null || candidate.isAfter(current) ? candidate : current;
    }
}
