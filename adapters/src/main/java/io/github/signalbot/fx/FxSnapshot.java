package io.github.signalbot.fx;

import io.github.signalbot.domain.model.Ccy;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * The KZT rates of one day, both currencies from the same reading, so one conversion never mixes two days (D-016).
 *
 * @param usdKzt KZT for one USD, {@code > 0}
 * @param eurKzt KZT for one EUR, {@code > 0}
 * @param date   the day the source states for the rates; {@code null} for the configured constants, which have none
 * @param source {@link #FIXED} or {@link #NBK}; stored with every booking
 */
public record FxSnapshot(BigDecimal usdKzt, BigDecimal eurKzt, LocalDate date, String source) {

    public static final String FIXED = "FIXED";
    public static final String NBK = "NBK";

    public FxSnapshot {
        requirePositive("USD", usdKzt);
        requirePositive("EUR", eurKzt);
    }

    public BigDecimal rateOf(Ccy currency) {
        return switch (currency) {
            case KZT -> BigDecimal.ONE;
            case USD -> usdKzt;
            case EUR -> eurKzt;
        };
    }

    private static void requirePositive(String currency, BigDecimal rate) {
        if (rate == null || rate.signum() <= 0) {
            throw new IllegalArgumentException(currency + "/KZT rate must be > 0, was " + rate);
        }
    }
}
