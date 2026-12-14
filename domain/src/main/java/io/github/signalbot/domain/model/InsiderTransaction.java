package io.github.signalbot.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;

/**
 * One transaction reported on an insider filing (SEC Form 4). Context for a verdict, never a trading signal.
 *
 * @param accessionNumber  the filing's accession number
 * @param issuerCik        the issuer's CIK
 * @param issuerTicker     the issuer's trading symbol
 * @param ownerCik         the reporting owner's CIK
 * @param ownerName        the reporting owner's name
 * @param roles            the owner's relationships to the issuer (copied, unmodifiable)
 * @param officerTitle     the officer title; may be null
 * @param transactionDate  the date of the transaction (not the filing date)
 * @param transactionCode  the Form 4 transaction code, e.g. {@code P} for an open-market purchase
 * @param shares           number of shares in the transaction
 * @param pricePerShare    price per share; may be null (a gift has no price)
 * @param acquiredDisposed {@code 'A'} (acquired) or {@code 'D'} (disposed)
 * @param sharesOwnedAfter shares owned after the transaction
 * @param direct           true for direct ownership, false for indirect
 * @param amendment        true when reported on an amended filing (Form 4/A)
 * @throws IllegalArgumentException if a required field is null, {@code shares}, {@code pricePerShare}
 *                                  or {@code sharesOwnedAfter} is negative, or {@code acquiredDisposed}
 *                                  is neither {@code 'A'} nor {@code 'D'}
 */
public record InsiderTransaction(
        String accessionNumber,
        String issuerCik,
        String issuerTicker,
        String ownerCik,
        String ownerName,
        Set<InsiderRole> roles,
        String officerTitle,
        LocalDate transactionDate,
        String transactionCode,
        BigDecimal shares,
        BigDecimal pricePerShare,
        char acquiredDisposed,
        BigDecimal sharesOwnedAfter,
        boolean direct,
        boolean amendment
) {

    public InsiderTransaction {
        requireNonNull(accessionNumber, "accessionNumber");
        requireNonNull(issuerCik, "issuerCik");
        requireNonNull(issuerTicker, "issuerTicker");
        requireNonNull(ownerCik, "ownerCik");
        requireNonNull(ownerName, "ownerName");
        requireNonNull(roles, "roles");
        if (roles.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("roles contains null");
        }
        roles = Set.copyOf(roles);
        requireNonNull(transactionDate, "transactionDate");
        requireNonNull(transactionCode, "transactionCode");
        requireNonNegative(shares, "shares");
        if (pricePerShare != null && pricePerShare.signum() < 0) {
            throw new IllegalArgumentException("negative pricePerShare " + pricePerShare);
        }
        if (acquiredDisposed != 'A' && acquiredDisposed != 'D') {
            throw new IllegalArgumentException("acquiredDisposed must be A or D, was '" + acquiredDisposed + "'");
        }
        requireNonNegative(sharesOwnedAfter, "sharesOwnedAfter");
    }

    private static void requireNonNull(Object value, String field) {
        if (Objects.isNull(value)) {
            throw new IllegalArgumentException(field + " is null");
        }
    }

    private static void requireNonNegative(BigDecimal value, String field) {
        requireNonNull(value, field);
        if (value.signum() < 0) {
            throw new IllegalArgumentException("negative " + field + " " + value);
        }
    }
}
