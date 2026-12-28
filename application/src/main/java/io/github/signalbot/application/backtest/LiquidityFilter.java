package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * The liquidity part of the market universe (D-010 §5): a symbol may be traded on day D only if its <b>raw</b>
 * close of D is at least {@link #MIN_RAW_CLOSE_USD} and the average dollar volume (raw close × raw volume) of the
 * {@link #ADV_SESSIONS} sessions <b>before</b> D is at least {@link #MIN_ADV_USD}.
 *
 * <p>Both tests use the raw (unadjusted) series because they depend on the level of the day (D-010 §4): a later
 * split must not leak into a past filter. The filter sees the series only through a
 * {@link PointInTimeBars.BarView} as of D, so no bar after D can be read. The volume of D itself does not count.
 * The thresholds are D-010's starting values (D-005): they change only through a backtest.
 */
public final class LiquidityFilter {

    /** Minimum raw close of day D, in USD (D-010 §5 starting value). */
    public static final BigDecimal MIN_RAW_CLOSE_USD = new BigDecimal("5");

    /** Minimum average dollar volume of the sessions before D, in USD (D-010 §5 starting value). */
    public static final BigDecimal MIN_ADV_USD = new BigDecimal("20000000");

    /** Number of sessions before D the average dollar volume is taken over (D-010 §5 starting value). */
    public static final int ADV_SESSIONS = 20;

    private LiquidityFilter() {
    }

    /**
     * @param raw the raw (unadjusted) bars of one symbol as of day D ({@link PointInTimeBars.BarView#asOf()})
     * @return true if the symbol passes both liquidity tests on D; false if it fails one, has no bar on D, or has
     *         fewer than {@link #ADV_SESSIONS} sessions before D
     */
    public static boolean passes(PointInTimeBars.BarView raw) {
        return passes(raw, MIN_RAW_CLOSE_USD, MIN_ADV_USD);
    }

    /** {@link #passes(PointInTimeBars.BarView)} with other thresholds, for a backtest on a wider market. */
    public static boolean passes(PointInTimeBars.BarView raw, BigDecimal minRawClose, BigDecimal minAdvUsd) {
        Objects.requireNonNull(raw, "raw");
        LocalDate day = raw.asOf();
        List<DailyBar> bars = raw.bars();
        if (bars.isEmpty() || !bars.get(bars.size() - 1).date().equals(day)) {
            return false; // no bar on D: not in the universe that day (D-010 §5)
        }
        if (bars.get(bars.size() - 1).close().compareTo(minRawClose) < 0) {
            return false;
        }
        int before = bars.size() - 1; // bars strictly before D
        if (before < ADV_SESSIONS) {
            return false;
        }
        BigDecimal dollarVolume = BigDecimal.ZERO;
        for (DailyBar bar : bars.subList(before - ADV_SESSIONS, before)) {
            dollarVolume = dollarVolume.add(bar.close().multiply(BigDecimal.valueOf(bar.volume())));
        }
        // average ≥ minimum ⇔ sum ≥ minimum × sessions; exact, no division
        return dollarVolume.compareTo(minAdvUsd.multiply(BigDecimal.valueOf(ADV_SESSIONS))) >= 0;
    }
}
