package io.github.signalbot.application.result;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * The bot's result after everything it cost, next to the same money kept in SPY (D-019). All amounts in KZT unless the
 * name says otherwise. Pure.
 *
 * @param startKzt    value of the wallet at the start
 * @param nowKzt      value of the wallet now; the fees paid are already out of it
 * @param feesKzt     fees paid since the start, for information: not subtracted again
 * @param taxKzt      tax accrued since the start; the wallet keeps it aside in a ledger, so it is subtracted here
 * @param claudeUsd   what Claude cost, USD
 * @param startUsdKzt the rate at the start
 * @param nowUsdKzt   the rate now
 * @param spyGrowth   SPY now divided by SPY at the start, dividends reinvested, in USD (1.02 = +2 %)
 */
public record NetResult(BigDecimal startKzt, BigDecimal nowKzt, BigDecimal feesKzt, BigDecimal taxKzt,
                        BigDecimal claudeUsd, BigDecimal startUsdKzt, BigDecimal nowUsdKzt, BigDecimal spyGrowth) {

    private static final MathContext MC = MathContext.DECIMAL64;

    public NetResult {
        positive(startKzt, "startKzt");
        positive(startUsdKzt, "startUsdKzt");
        positive(nowUsdKzt, "nowUsdKzt");
        positive(spyGrowth, "spyGrowth");
    }

    public BigDecimal claudeKzt() {
        return claudeUsd.multiply(nowUsdKzt);
    }

    /** Profit or loss after fees, tax and Claude. */
    public BigDecimal netKzt() {
        return nowKzt.subtract(startKzt).subtract(taxKzt).subtract(claudeKzt());
    }

    public BigDecimal netPct() {
        return pct(netKzt().divide(startKzt, MC));
    }

    /** What the starting money would have earned in SPY, the change of the dollar rate included. */
    public BigDecimal spyKzt() {
        return startKzt.multiply(spyGrowth).multiply(nowUsdKzt).divide(startUsdKzt, MC).subtract(startKzt);
    }

    public BigDecimal spyPct() {
        return pct(spyKzt().divide(startKzt, MC));
    }

    /** SPY's own change in USD. */
    public BigDecimal spyUsdPct() {
        return pct(spyGrowth.subtract(BigDecimal.ONE));
    }

    /** Percentage points the bot is ahead of SPY (negative: behind). */
    public BigDecimal aheadPct() {
        return pct(netKzt().subtract(spyKzt()).divide(startKzt, MC));
    }

    private static BigDecimal pct(BigDecimal fraction) {
        return fraction.movePointRight(2).setScale(2, RoundingMode.HALF_UP);
    }

    private static void positive(BigDecimal value, String name) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be > 0, was " + value);
        }
    }
}
