package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Converts between the split-adjusted and the raw (unadjusted) price series of one symbol (D-010 §4).
 *
 * <p>Rules work on adjusted bars; anything that depends on the <em>level</em> of a day — {@code close ≥ 5 USD}, a
 * screener's {@code price ≤ max}, share counts and the per-share fee — uses the raw series of that day. The scale
 * of a day is {@code raw close ÷ adjusted close} of that day. Every lookup goes through
 * {@link PointInTimeBars#view(LocalDate)} as of the day asked, so no bar after it is ever read.
 */
public final class PriceScale {

    private static final MathContext PRECISION = MathContext.DECIMAL64;

    private final PointInTimeBars adjusted;
    private final PointInTimeBars raw;

    /**
     * @param adjusted the split-adjusted bars of the symbol, oldest first, one per date
     * @param raw      the raw bars of the same symbol, oldest first, one per date
     * @throws IllegalArgumentException if a list is null, unsorted or has a repeated date
     */
    public PriceScale(List<DailyBar> adjusted, List<DailyBar> raw) {
        this.adjusted = new PointInTimeBars(adjusted);
        this.raw = new PointInTimeBars(raw);
    }

    /**
     * @param day a trading day present in both series
     * @return raw close ÷ adjusted close of {@code day}
     * @throws IllegalArgumentException if either series has no bar on {@code day}
     * @throws IllegalStateException    if the adjusted close of {@code day} is zero
     */
    public BigDecimal scale(LocalDate day) {
        Objects.requireNonNull(day, "day");
        return closeOf(raw, day, "raw").divide(nonZeroAdjustedClose(day), PRECISION);
    }

    /**
     * @param adjustedPrice a price on the adjusted scale
     * @param day           the day whose level is wanted
     * @return the same price on the raw scale of {@code day}
     */
    public BigDecimal raw(BigDecimal adjustedPrice, LocalDate day) {
        Objects.requireNonNull(adjustedPrice, "adjustedPrice");
        return adjustedPrice.multiply(scale(day), PRECISION);
    }

    /**
     * Shares held on {@code day} for {@code sharesAtEntry} bought on {@code entryDay}: a 2-for-1 split in between
     * doubles them. The result is {@link #exactShares} rounded to the nearest whole share (half up), so a rounded
     * adjusted close does not lose a share to noise (Backlog run, BT-034).
     *
     * @param sharesAtEntry shares bought on {@code entryDay}, not negative
     * @param entryDay      the day the shares were bought
     * @param day           a day not before {@code entryDay}
     * @return the shares held on {@code day}
     * @throws IllegalArgumentException if {@code sharesAtEntry} is negative, {@code day} is before
     *                                  {@code entryDay}, or a series has no bar on either day
     */
    public long shares(long sharesAtEntry, LocalDate entryDay, LocalDate day) {
        return exactShares(sharesAtEntry, entryDay, day).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * The share count of {@link #shares} before its rounding: {@code shares × raw(entry) × adjusted(day) ÷
     * (adjusted(entry) × raw(day))}, {@link MathContext#DECIMAL64}. A 1-for-100 reverse split turns 40 shares
     * into 0.4 (Backlog run, AUTO-20261215-9: such a position is closed as cash in lieu).
     *
     * @param sharesAtEntry shares bought on {@code entryDay}, not negative
     * @param entryDay      the day the shares were bought
     * @param day           a day not before {@code entryDay}
     * @return the fractional shares held on {@code day}
     * @throws IllegalArgumentException if {@code sharesAtEntry} is negative, {@code day} is before
     *                                  {@code entryDay}, or a series has no bar on either day
     */
    public BigDecimal exactShares(long sharesAtEntry, LocalDate entryDay, LocalDate day) {
        Objects.requireNonNull(entryDay, "entryDay");
        Objects.requireNonNull(day, "day");
        if (sharesAtEntry < 0) {
            throw new IllegalArgumentException("negative shares " + sharesAtEntry);
        }
        if (day.isBefore(entryDay)) {
            throw new IllegalArgumentException("day " + day + " is before the entry day " + entryDay);
        }
        // shares × scale(entry) ÷ scale(day), kept as one fraction before the single rounding in shares
        BigDecimal numerator = BigDecimal.valueOf(sharesAtEntry)
                .multiply(closeOf(raw, entryDay, "raw"))
                .multiply(nonZeroAdjustedClose(day));
        BigDecimal denominator = nonZeroAdjustedClose(entryDay).multiply(nonZeroRawClose(day));
        return numerator.divide(denominator, PRECISION);
    }

    private BigDecimal nonZeroAdjustedClose(LocalDate day) {
        BigDecimal close = closeOf(adjusted, day, "adjusted");
        if (close.signum() == 0) {
            throw new IllegalStateException("adjusted close is zero on " + day);
        }
        return close;
    }

    private BigDecimal nonZeroRawClose(LocalDate day) {
        BigDecimal close = closeOf(raw, day, "raw");
        if (close.signum() == 0) {
            throw new IllegalStateException("raw close is zero on " + day);
        }
        return close;
    }

    private static BigDecimal closeOf(PointInTimeBars series, LocalDate day, String name) {
        try {
            return series.view(day).on(day).close();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("no " + name + " bar on " + day, e);
        }
    }
}
