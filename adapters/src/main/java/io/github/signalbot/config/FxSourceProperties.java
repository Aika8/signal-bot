package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where the KZT rates come from (D-016). The configured constants themselves stay in {@link FxProperties}.
 *
 * @param source     {@code fixed}: the constants of {@link FxProperties}, no network; {@code nbk}: the official rates
 *                   of the National Bank of Kazakhstan, never falling back to the constants
 * @param maxAgeDays {@code nbk} only: a rate whose own date is more than this many calendar days before today
 *                   (Almaty) is stale and no new BUY is sized with it; {@code >= 1}, as a rate of yesterday is normal
 * @param nbkUrl     the bank's feed of current official rates
 */
@ConfigurationProperties(prefix = "signalbot.fx")
public record FxSourceProperties(
        @DefaultValue("fixed") Source source,
        @DefaultValue("5") int maxAgeDays,
        @DefaultValue("https://nationalbank.kz/rss/rates_all.xml") String nbkUrl) {

    /** The two sources there are. */
    public enum Source { FIXED, NBK }

    public FxSourceProperties {
        if (maxAgeDays < 1) {
            throw new IllegalArgumentException("signalbot.fx.max-age-days must be >= 1, was " + maxAgeDays);
        }
    }
}
