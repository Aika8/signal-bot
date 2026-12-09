package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/**
 * Paper wallet tuning. Every value is checked at construction, so a bad environment value stops the start-up with
 * the property's name instead of booking wrong money (D-001, D-011). Zero is allowed everywhere (tests use it).
 *
 * @param seedKzt          starting cash for a pristine wallet (KZT), {@code >= 0}
 * @param feeRate          non-US fallback fee as a fraction of notional (0.001 == 0.1%), {@code >= 0}
 * @param feePerShareUsd   US venue: fee per share (USD), {@code >= 0}
 * @param feePerOrderUsd   US venue: fixed fee per order (USD), {@code >= 0}
 * @param taxRate          fraction of realized gains accrued as tax (0.10 == 10%), in {@code [0, 1)}
 * @param fillDelaySeconds delay used by the execution scheduler before taking the fill quote, {@code >= 0}
 */
@ConfigurationProperties(prefix = "signalbot.paper")
public record PaperWalletProperties(
        BigDecimal seedKzt,
        BigDecimal feeRate,
        BigDecimal feePerShareUsd,
        BigDecimal feePerOrderUsd,
        BigDecimal taxRate,
        int fillDelaySeconds) {

    public PaperWalletProperties {
        requireNonNegative("signalbot.paper.seed-kzt", seedKzt);
        requireNonNegative("signalbot.paper.fee-rate", feeRate);
        requireNonNegative("signalbot.paper.fee-per-share-usd", feePerShareUsd);
        requireNonNegative("signalbot.paper.fee-per-order-usd", feePerOrderUsd);
        requireNonNegative("signalbot.paper.tax-rate", taxRate);
        if (taxRate.compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("signalbot.paper.tax-rate must be in [0, 1), was " + taxRate);
        }
        if (fillDelaySeconds < 0) {
            throw new IllegalArgumentException(
                    "signalbot.paper.fill-delay-seconds must be >= 0, was " + fillDelaySeconds);
        }
    }

    private static void requireNonNegative(String property, BigDecimal value) {
        if (value == null || value.signum() < 0) {
            throw new IllegalArgumentException(property + " must be >= 0, was " + value);
        }
    }
}
