package io.github.signalbot.application.scan;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Tells common stock from everything else by the flags and the security name of the Nasdaq symbol file (D-017). Pure.
 *
 * <p>The file has flags only for ETFs and test issues; the rest is in the name ("… Warrants, each …", "… Depositary
 * Shares …"). The rules were checked against the whole file of 2026-12-29. A name that says nothing about its kind
 * ("Visa Inc.", "AT&T Inc.") is common stock.
 *
 * <p>Known limit: the NYSE part of the file calls many depositary receipts plain "Common Stock" or gives no kind at
 * all ("Novo Nordisk A/S Common Stock"), so those are listed by hand in {@link #UNLABELLED_RECEIPTS}. A receipt
 * missing from that list passes as common stock. New York registry shares (ASML, Philips, STMicroelectronics) are
 * the company's own shares and count as common stock.
 */
public final class ListingClassifier {

    /** Depositary receipts the file does not label as such; extend when one shows up on a shortlist. */
    static final Set<String> UNLABELLED_RECEIPTS = Set.of(
            "AKO.A", "AKO.B", "ASR", "BBVA", "BCS", "BP", "BVN", "CCU", "CHT", "DEO", "E", "EMBJ", "EQNR", "FMX",
            "GGB", "HDB", "HMC", "HMY", "HSBC", "IBN", "ING", "KB", "KEP", "MUFG", "NVO", "NVS", "PAC", "PAM", "PUK",
            "RDY", "RIO", "SID", "SKM", "SQM", "TEO", "TGS", "TKC", "TLK", "TM", "TSM", "UMC", "WIT");

    private static final Pattern WHEN_ISSUED = pattern("\\bwhen[- ]issued\\b");
    /**
     * A when-issued line has a symbol of its own: "KBR.V", on Nasdaq a fifth letter V ("FLEXV"). The name alone is not
     * enough: the file kept "Common Stock When-Issued" for CEG and SNDK long after they began to trade normally.
     */
    private static final Pattern WHEN_ISSUED_SYMBOL = pattern("^([A-Z]+\\.V|[A-Z]{4}V)$");
    /** "Units, each consisting of one share and one warrant": checked before the warrant rule, which it meets too. */
    private static final Pattern BUNDLE = pattern("\\bunits?\\b.*\\bconsist");
    private static final Pattern WARRANT = pattern("\\bwarrants?\\b");
    private static final Pattern AMERICAN_RECEIPT =
            pattern("\\bamerican deposit[ao]ry\\b|\\bAD[SR]s?\\b(?!-)|\\bdeposit[ao]ry receipts?\\b");

    private static final String FUND_SPONSORS = "blackrock|nuveen|eaton vance|pimco|invesco|franklin|voya"
            + "|western asset|dws|mfs|pgim|gamco|gabelli|abrdn|aberdeen|john hancock|calamos|cohen & steers|putnam"
            + "|barings|royce";
    private static final Pattern FUND =
            pattern("\\bfunds?\\b|\\bclosed[- ]end\\b|\\bbusiness development company\\b");
    /** Funds that are trusts by name … */
    private static final Pattern FUND_TRUST = pattern(
            "\\b(" + FUND_SPONSORS + ")\\b.*\\b(trust|beneficial (interest|ownership))\\b"
            + "|\\b(municipal|income|dividend|bond|premium|term)\\b.*\\btrust\\b"
            + "|\\b(gold|silver|platinum|palladium|bitcoin|ether|ethereum|commodity)\\b.*\\btrust\\b");
    /** … and real estate companies that are trusts by name too ("Alpine Income Property Trust"), but not funds. */
    private static final Pattern REAL_ESTATE =
            pattern("\\brealty\\b|\\bpropert(y|ies)\\b|\\breal estate\\b|\\breit\\b");

    /** A name that ends as a share class … */
    private static final Pattern ENDS_AS_SHARES = pattern(
            "(common stock|common shares?|ordinary shares?|ord shares?|capital stock)(\\s*\\([^)]*\\)|\\s+new)?[ .]*$");
    /** … and does not merely mention it as what a warrant, right or unit is worth. */
    private static final Pattern DERIVED = pattern(
            "\\b(each|representing|repstg|purchase|entitl\\w*|consisting|exercisable|receive|convert)\\b");

    /** Checked in this order, only for names that are not plainly shares. */
    private static final List<Map.Entry<ListingClass, Pattern>> BY_NAME = List.of(
            Map.entry(ListingClass.RIGHT, pattern("\\brights?\\b")),
            Map.entry(ListingClass.PREFERRED, pattern("\\bpreferred\\b|\\bpreference\\b|\\bpfd\\b|\\bprd\\b")),
            Map.entry(ListingClass.UNIT, pattern("\\bunits?\\b|\\blimited partner")),
            Map.entry(ListingClass.DEPOSITARY_RECEIPT, pattern("\\bdeposit[ao]ry\\b|\\bdep shs\\b")),
            Map.entry(ListingClass.NOTE, pattern("\\bnotes?\\b|\\bbonds?\\b|\\bdebentures?\\b|\\bETNs?\\b|\\bdue\\b"
                    + "|\\bSTRATS\\b|\\bCorTS\\b|\\btr (ctfs?|certs?)\\b|\\bcertificates?\\b|\\bzones\\b"
                    + "|\\bcapital trust\\b")));

    private ListingClassifier() {
    }

    /** @param security the symbol's row in the file, or {@code null} when it has none */
    public static ListingClass classify(ListedSecurity security) {
        if (security == null) {
            return ListingClass.NOT_IN_SYMBOL_FILE;
        }
        if (security.testIssue()) {
            return ListingClass.TEST_ISSUE;
        }
        if (security.etf()) {
            return ListingClass.ETF;
        }
        String name = security.name();
        if (WHEN_ISSUED.matcher(name).find() && WHEN_ISSUED_SYMBOL.matcher(security.symbol()).find()) {
            return ListingClass.WHEN_ISSUED;
        }
        if (BUNDLE.matcher(name).find() && !AMERICAN_RECEIPT.matcher(name).find()) {
            return ListingClass.UNIT;
        }
        if (WARRANT.matcher(name).find()) {
            return ListingClass.WARRANT;
        }
        if (AMERICAN_RECEIPT.matcher(name).find() || UNLABELLED_RECEIPTS.contains(security.symbol())) {
            return ListingClass.DEPOSITARY_RECEIPT;
        }
        if (security.symbol().indexOf('$') >= 0) {
            return ListingClass.PREFERRED;   // the file writes preferreds as BAC$B
        }
        if (FUND.matcher(name).find()
                || FUND_TRUST.matcher(name).find() && !REAL_ESTATE.matcher(name).find()) {
            return ListingClass.FUND;
        }
        if (ENDS_AS_SHARES.matcher(name).find() && !DERIVED.matcher(name).find()) {
            return ListingClass.COMMON_STOCK;
        }
        for (Map.Entry<ListingClass, Pattern> rule : BY_NAME) {
            if (rule.getValue().matcher(name).find()) {
                return rule.getKey();
            }
        }
        return ListingClass.COMMON_STOCK;
    }

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }
}
