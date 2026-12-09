package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/**
 * KZT-per-unit rates for foreign currencies (config for now).
 *
 * <p>Both rates must be present and strictly positive: a zero or missing rate would turn every foreign amount into
 * 0 KZT, so the service refuses to start instead (D-001, D-011).
 */
@ConfigurationProperties(prefix = "signalbot.fx")
public record FxProperties(BigDecimal usdKzt, BigDecimal eurKzt) {

    public FxProperties {
        requirePositive("signalbot.fx.usd-kzt", usdKzt);
        requirePositive("signalbot.fx.eur-kzt", eurKzt);
    }

    private static void requirePositive(String property, BigDecimal value) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(property + " must be > 0, was " + value);
        }
    }
}
