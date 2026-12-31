package io.github.signalbot.application.scan;

import java.math.BigDecimal;

/**
 * The thresholds of the market scan (D-017); every bound is inclusive. They choose what to look at and are not
 * strategy parameters: risk, stop and size stay those of the live path.
 *
 * @param minTurnoverUsd lowest average daily turnover (close × volume), USD
 * @param minPriceUsd    lowest last close, USD
 * @param minAtrPct      lowest ATR(14), percent of the last close
 * @param maxAtrPct      highest ATR(14), percent of the last close
 * @param perSector      how many companies each sector may put on the shortlist
 */
public record ScanLimits(BigDecimal minTurnoverUsd, BigDecimal minPriceUsd, BigDecimal minAtrPct,
                         BigDecimal maxAtrPct, int perSector) {

    public ScanLimits {
        requirePositive(minTurnoverUsd, "min-turnover-usd");
        requirePositive(minPriceUsd, "min-price-usd");
        requirePositive(minAtrPct, "min-atr-pct");
        requirePositive(maxAtrPct, "max-atr-pct");
        if (minAtrPct.compareTo(maxAtrPct) > 0) {
            throw new IllegalArgumentException("min-atr-pct (" + minAtrPct + ") must not exceed max-atr-pct ("
                    + maxAtrPct + ")");
        }
        if (perSector < 1) {
            throw new IllegalArgumentException("per-sector must be at least 1, was " + perSector);
        }
    }

    private static void requirePositive(BigDecimal value, String name) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be > 0, was " + value);
        }
    }
}
