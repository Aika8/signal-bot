package io.github.signalbot.config;

import io.github.signalbot.application.calendar.TradingDays;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Risk settings of the live path.
 *
 * <p>A negative blackout is refused at startup: it would silently switch the blackout off while the config still
 * looks like it sets one (D-001, D-011). Only {@code 0} switches it off (D-006). A blackout above
 * {@link TradingDays#MAX_TRADING_DAYS} is refused too: the 14-day horizon of {@link TradingDays} would silently cut
 * it down to that maximum.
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
        if (earningsBlackoutTradingDays > TradingDays.MAX_TRADING_DAYS) {
            throw new IllegalArgumentException("signalbot.risk.earnings-blackout-trading-days must be <= "
                    + TradingDays.MAX_TRADING_DAYS + " (the most trading days the 14-day horizon holds), was "
                    + earningsBlackoutTradingDays);
        }
    }

    /** The blackout switched off: the behaviour before D-006. */
    public static RiskProperties blackoutOff() {
        return new RiskProperties(0);
    }
}
