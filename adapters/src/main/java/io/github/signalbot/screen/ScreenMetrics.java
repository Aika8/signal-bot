package io.github.signalbot.screen;

import io.github.signalbot.application.screen.ScreenRule;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Screen metrics of the screener; every method delegates to {@link ScreenRule} (D-010 §2, §7). */
public final class ScreenMetrics {

    private ScreenMetrics() {
    }

    /**
     * ATR as a percent of {@code last}: see {@link ScreenRule#atrPercent(List, BigDecimal)}.
     *
     * @param bars completed daily bars, oldest first
     * @throws IllegalStateException    with "no ATR (n bars)" when there are fewer than 15 bars
     * @throws IllegalArgumentException when {@code last} is missing or zero
     */
    public static BigDecimal atrPercent(List<DailyBar> bars, BigDecimal last) {
        return ScreenRule.atrPercent(bars, last);
    }

    /** ADV in millions of shares: see {@link ScreenRule#advMillions}. */
    public static BigDecimal advMillions(List<Bar> bars) {
        if (bars == null) {
            return ScreenRule.advMillions(null);
        }
        List<DailyBar> daily = new ArrayList<>(bars.size());
        for (int i = 0; i < bars.size(); i++) {
            daily.add(volumeOnly(i, bars.get(i)));
        }
        return ScreenRule.advMillions(daily);
    }

    /** PASS rule: see {@link ScreenRule#pass}. */
    public static boolean pass(BigDecimal price, BigDecimal advMillions, BigDecimal atrPercent, BigDecimal maxPrice) {
        return ScreenRule.pass(price, advMillions, atrPercent, maxPrice);
    }

    /**
     * A {@link Bar} as a {@link DailyBar} for the volume average only: {@code Bar} has no date or open, so the date
     * is a placeholder and the open is the close; ADV reads the volume alone.
     */
    private static DailyBar volumeOnly(int index, Bar bar) {
        return new DailyBar(LocalDate.EPOCH.plusDays(index), bar.close(), bar.high(), bar.low(), bar.close(),
                bar.volume());
    }
}
