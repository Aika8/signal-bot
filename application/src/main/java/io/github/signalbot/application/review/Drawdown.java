package io.github.signalbot.application.review;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Maximum drawdown and longest losing streak of a sequence of closed trades in R, in the order they closed. The one
 * place these rules live; the weekly journal and the lab report both use it.
 *
 * <ul>
 *   <li>The equity curve in R starts at 0 and adds each trade's R. The running peak starts at 0 too, so losses
 *       before the first win count as drawdown.</li>
 *   <li>{@code maxDrawdownR} = the largest fall of the curve below its running peak, as a positive number (0 when
 *       the curve never falls), scale 4, {@link RoundingMode#HALF_UP}.</li>
 *   <li>{@code longestLosingStreak} = the most consecutive trades below 0R. A 0R trade is not a loss (as in
 *       {@link Expectancy}) and ends a streak.</li>
 *   <li>No trades: both are 0.</li>
 * </ul>
 *
 * @param maxDrawdownR        maximum peak-to-trough fall of the cumulative R, ≥ 0
 * @param longestLosingStreak most consecutive losing trades, ≥ 0
 */
public record Drawdown(BigDecimal maxDrawdownR, int longestLosingStreak) {

    private static final int SCALE = 4;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    /**
     * @param rs results of closed trades in R, in closing order, not null, no null elements
     * @throws IllegalArgumentException if {@code rs} or an element is null
     */
    public static Drawdown of(List<BigDecimal> rs) {
        if (rs == null) {
            throw new IllegalArgumentException("rs is required");
        }
        BigDecimal equity = BigDecimal.ZERO;
        BigDecimal peak = BigDecimal.ZERO;
        BigDecimal maxDrawdown = BigDecimal.ZERO;
        int streak = 0;
        int longest = 0;
        for (BigDecimal r : rs) {
            if (r == null) {
                throw new IllegalArgumentException("a result in R is null");
            }
            equity = equity.add(r);
            if (equity.compareTo(peak) > 0) {
                peak = equity;
            }
            BigDecimal fall = peak.subtract(equity);
            if (fall.compareTo(maxDrawdown) > 0) {
                maxDrawdown = fall;
            }
            if (r.signum() < 0) {
                streak++;
                longest = Math.max(longest, streak);
            } else {
                streak = 0;
            }
        }
        return new Drawdown(maxDrawdown.setScale(SCALE, ROUNDING), longest);
    }
}
