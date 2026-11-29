package io.github.signalbot.application.screen;

import io.github.signalbot.application.risk.Atr;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * The screener's PASS rule (D-010 §7, R3): raw price &le; max, ADV &ge; 5 M shares and ATR% in [2, 4] over the
 * screener's {@link #BARS} daily bars. The one place the rule lives; the screener and the backtest share it.
 */
public final class ScreenRule {

    /** Completed daily bars the screener asks for. */
    public static final int BARS = 60;

    private static final int ATR_PERIOD = 14;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static final BigDecimal ADV_MIN = BigDecimal.valueOf(5);
    private static final BigDecimal ATR_MIN = new BigDecimal("2.0");
    private static final BigDecimal ATR_MAX = new BigDecimal("4.0");

    private ScreenRule() {
    }

    /**
     * ATR as a percent of the last close of the same bars (scale-free: a split-adjusted series gives the same
     * value as the raw one): Wilder's ATR(14) from {@link Atr#wilder} (D-002) / last close × 100, scale 2.
     *
     * @param bars completed daily bars, oldest first
     * @throws IllegalStateException    with "no ATR (n bars)" when there are fewer than 15 bars
     * @throws IllegalArgumentException when the last close is zero
     */
    public static BigDecimal atrPercent(List<DailyBar> bars) {
        BigDecimal atr = atr(bars);
        return percentOf(atr, bars.get(bars.size() - 1).close());
    }

    /**
     * ATR as a percent of a given reference price: Wilder's ATR(14) / {@code reference} × 100, scale 2.
     *
     * @param bars      completed daily bars, oldest first
     * @param reference the price the ATR is measured against
     * @throws IllegalStateException    with "no ATR (n bars)" when there are fewer than 15 bars
     * @throws IllegalArgumentException when {@code reference} is missing or zero
     */
    public static BigDecimal atrPercent(List<DailyBar> bars, BigDecimal reference) {
        if (reference == null || reference.signum() == 0) {
            throw new IllegalArgumentException("no last price for ATR%: " + reference);
        }
        return percentOf(atr(bars), reference);
    }

    /**
     * Average daily volume in millions of shares: the mean volume rounded HALF_UP to whole shares, then / 1 000 000
     * at scale 2. No bars give zero.
     */
    public static BigDecimal advMillions(List<DailyBar> bars) {
        if (bars == null || bars.isEmpty()) {
            return BigDecimal.ZERO;
        }
        long sum = 0;
        for (DailyBar b : bars) {
            sum += b.volume();
        }
        return BigDecimal.valueOf(sum)
                .divide(BigDecimal.valueOf(bars.size()), 0, RoundingMode.HALF_UP)
                .divide(MILLION, 2, RoundingMode.HALF_UP);
    }

    /** PASS: {@code price ≤ maxPrice}, ADV ≥ 5 M and ATR% in [2, 4]; every bound is inclusive. */
    public static boolean pass(BigDecimal price, BigDecimal advMillions, BigDecimal atrPercent, BigDecimal maxPrice) {
        return price.compareTo(maxPrice) <= 0
                && advMillions.compareTo(ADV_MIN) >= 0
                && atrPercent.compareTo(ATR_MIN) >= 0
                && atrPercent.compareTo(ATR_MAX) <= 0;
    }

    private static BigDecimal atr(List<DailyBar> bars) {
        return Atr.wilder(bars, ATR_PERIOD)
                .orElseThrow(() -> new IllegalStateException("no ATR (" + bars.size() + " bars)"));
    }

    private static BigDecimal percentOf(BigDecimal atr, BigDecimal reference) {
        if (reference.signum() == 0) {
            throw new IllegalArgumentException("no last price for ATR%: " + reference);
        }
        return atr.divide(reference, 6, RoundingMode.HALF_UP).multiply(HUNDRED).setScale(2, RoundingMode.HALF_UP);
    }
}
