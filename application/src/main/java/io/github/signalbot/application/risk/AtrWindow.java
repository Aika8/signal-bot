package io.github.signalbot.application.risk;

import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * The ATR window of the live path, shared with the backtest (D-010 §2): Wilder's ATR(14) over the last 30 daily
 * bars. Wilder's value depends on how many bars it smooths over, so every caller takes the same window from here.
 */
public final class AtrWindow {

    /** Daily bars used: ATR(14) needs 15, the rest lets Wilder's smoothing settle. */
    public static final int BARS = 30;
    /** Smoothing period (D-002). */
    public static final int PERIOD = 14;

    private AtrWindow() {
    }

    /**
     * {@link Atr#wilder} with {@link #PERIOD} over the last {@link #BARS} of the given bars; older bars are ignored.
     *
     * @param barsUpToDay completed daily bars, oldest first, the last one being the decision day
     * @return the ATR, or empty when there are fewer than {@code PERIOD + 1} bars
     */
    public static Optional<BigDecimal> atr(List<DailyBar> barsUpToDay) {
        int size = barsUpToDay.size();
        List<DailyBar> window = size > BARS ? barsUpToDay.subList(size - BARS, size) : barsUpToDay;
        return Atr.wilder(window, PERIOD);
    }
}
