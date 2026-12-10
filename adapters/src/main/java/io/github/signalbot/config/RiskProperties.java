package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Risk settings of the live path.
 *
 * <p>A negative blackout is refused at startup: it would silently switch the blackout off while the config still
 * looks like it sets one (D-001, D-011). Only {@code 0} switches it off (D-006).
 *
 * @param earningsBlackoutTradingDays D-006: no new BUY when the company reports earnings within this many trading
 *                                    days, today included (starting value 2, D-005); {@code 0} switches it off
 */
@ConfigurationProperties(prefix = "signalbot.risk")
public record RiskProperties(int earningsBlackoutTradingDays) {

    public RiskProperties {
        if (earningsBlackoutTradingDays < 0) {
            throw new IllegalArgumentException("signalbot.risk.earnings-blackout-trading-days must be >= 0 "
                    + "(0 switches the blackout off), was " + earningsBlackoutTradingDays);
        }
    }

    /** The blackout switched off: the behaviour before D-006. */
    public static RiskProperties blackoutOff() {
        return new RiskProperties(0);
    }
}
