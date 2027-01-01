package io.github.signalbot.application.scan;

import java.util.Objects;

/**
 * One row of the exchange symbol file, as far as the market scan needs it (D-017).
 *
 * @param symbol          the ticker as the file spells it
 * @param name            the security name; it says what kind of security it is ("… Common Stock", "… Warrants")
 * @param etf             the file's ETF flag
 * @param testIssue       the file's test-issue flag
 * @param financialStatus Nasdaq's status letter ({@code N} normal, {@code D} deficient, {@code E} late filings, …);
 *                        empty when the file has none. Recorded only, never a reason to reject.
 */
public record ListedSecurity(String symbol, String name, boolean etf, boolean testIssue, String financialStatus) {

    public ListedSecurity {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(name, "name");
        financialStatus = financialStatus == null ? "" : financialStatus.trim();
    }
}
