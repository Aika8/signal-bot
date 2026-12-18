package io.github.signalbot.config;

import io.github.signalbot.application.calendar.TradingDays;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/**
 * Trigger-engine tuning.
 *
 * <p>A negative earnings window is refused at startup: no date would fall inside it, so T3 would silently be off.
 * An earnings window above {@link TradingDays#MAX_TRADING_DAYS} is refused at startup: the 14-day horizon of
 * {@link TradingDays} would silently cut it down to that maximum.
 *
 * @param dryRun                   increment 3: log triggers instead of calling Claude
 * @param priceMovePct             T1 threshold (0.03 == 3%)
 * @param priceWindowMinutes       T1 window in minutes
 * @param debounceMinutes          at most one dispatch per symbol per this many minutes
 * @param earningsWithinTradingDays T3 window in trading days
 * @param newsPollCron             cron for the company-news poll
 * @param earningsPollCron         cron for the daily earnings poll
 */
@ConfigurationProperties(prefix = "signalbot.trigger")
public record TriggerProperties(
        boolean dryRun,
        BigDecimal priceMovePct,
        int priceWindowMinutes,
        int debounceMinutes,
        int earningsWithinTradingDays,
        String newsPollCron,
        String earningsPollCron) {

    public TriggerProperties {
        if (earningsWithinTradingDays < 0) {
            throw new IllegalArgumentException("signalbot.trigger.earnings-within-trading-days must be >= 0 "
                    + "(a negative window would switch T3 off), was " + earningsWithinTradingDays);
        }
        if (earningsWithinTradingDays > TradingDays.MAX_TRADING_DAYS) {
            throw new IllegalArgumentException("signalbot.trigger.earnings-within-trading-days must be <= "
                    + TradingDays.MAX_TRADING_DAYS + " (the most trading days the 14-day horizon holds), was "
                    + earningsWithinTradingDays);
        }
    }
}
