package io.github.signalbot.config;

import io.github.signalbot.application.scan.ScanLimits;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.net.URI;

/**
 * The market scan (D-017). The thresholds are checked at startup even when the scan is off. The switch
 * {@code signalbot.scan.enabled} and the {@code signalbot.scan.cron} are read where they are used ({@code ScanConfig},
 * {@code ScanJob}).
 *
 * @param minTurnoverUsd   lowest average daily turnover, USD
 * @param minPriceUsd      lowest last close, USD
 * @param minAtrPct        lowest ATR(14), percent of the close
 * @param maxAtrPct        highest ATR(14), percent of the close
 * @param perSector        companies each sector may put on the shortlist
 * @param minReturnedShare smallest share of the requested symbols that must come back with bars, (0, 1]
 * @param minFreshShare    smallest share of the requested symbols that must have a bar of the last session, (0, 1]
 * @param minListings      fewest rows the Nasdaq symbol file may have; fewer means a broken file
 * @param minCommonStocks  fewest common stocks both sources must agree on; fewer means a broken answer or join
 * @param profileCacheDays how long a stored company profile is used, days
 * @param symbolFileUrl    the Nasdaq Trader symbol file
 */
@ConfigurationProperties(prefix = "signalbot.scan")
public record ScanProperties(BigDecimal minTurnoverUsd, BigDecimal minPriceUsd, BigDecimal minAtrPct,
                             BigDecimal maxAtrPct, int perSector, BigDecimal minReturnedShare,
                             BigDecimal minFreshShare, int minListings, int minCommonStocks, int profileCacheDays,
                             URI symbolFileUrl) {

    private static final String PREFIX = "signalbot.scan.";

    public ScanProperties {
        try {
            new ScanLimits(minTurnoverUsd, minPriceUsd, minAtrPct, maxAtrPct, perSector);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(PREFIX + e.getMessage(), e);
        }
        requireShare(minReturnedShare, "min-returned-share");
        requireShare(minFreshShare, "min-fresh-share");
        requirePositive(minListings, "min-listings");
        requirePositive(minCommonStocks, "min-common-stocks");
        requirePositive(profileCacheDays, "profile-cache-days");
        if (symbolFileUrl == null || !symbolFileUrl.isAbsolute()) {
            throw new IllegalArgumentException(PREFIX + "symbol-file-url must be an absolute URL, was "
                    + symbolFileUrl);
        }
    }

    /** The thresholds as the rule takes them. */
    public ScanLimits limits() {
        return new ScanLimits(minTurnoverUsd, minPriceUsd, minAtrPct, maxAtrPct, perSector);
    }

    private static void requireShare(BigDecimal value, String name) {
        if (value == null || value.signum() <= 0 || value.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException(PREFIX + name + " must be in (0, 1], was " + value);
        }
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(PREFIX + name + " must be at least 1, was " + value);
        }
    }
}
