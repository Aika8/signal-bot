package io.github.signalbot.application.review;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Weekly numbers of closed trades in R. No formula of its own: E and the win rate come from {@link Expectancy},
 * the maximum drawdown and the longest losing streak from {@link Drawdown}; this class only groups.
 *
 * <ul>
 *   <li>A trade belongs to the ISO week (Monday to Sunday) of its exit date in {@link #ZONE Asia/Almaty}: a trade
 *       closed Sunday 23:30 Almaty belongs to that week, one closed Monday 00:10 Almaty to the next.</li>
 *   <li>Within a week, trades are taken in exit order (ties keep the given order); each week's drawdown curve
 *       starts at 0 on its own.</li>
 *   <li>Weeks come back oldest first; a week without trades is not listed. {@code sumR} is the plain sum, scale 4,
 *       {@link RoundingMode#HALF_UP}.</li>
 * </ul>
 */
public final class WeeklyR {

    /** The operator's time zone, in which the exit date and so the week is taken. */
    public static final ZoneId ZONE = ZoneId.of("Asia/Almaty");

    private static final int SCALE = 4;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private WeeklyR() {
    }

    /**
     * A closed trade.
     *
     * @param exitAt when the position closed, not null
     * @param r      its result in R, not null
     */
    public record ClosedTrade(Instant exitAt, BigDecimal r) {
    }

    /**
     * One week's numbers.
     *
     * @param weekStart           the Monday (Almaty date) the ISO week starts on
     * @param n                   number of closed trades
     * @param winRate             from {@link Expectancy#winRate()}
     * @param expectancy          E, from {@link Expectancy#expectancy()}
     * @param sumR                sum of the trades' R
     * @param maxDrawdownR        from {@link Drawdown#maxDrawdownR()}
     * @param longestLosingStreak from {@link Drawdown#longestLosingStreak()}
     */
    public record Week(LocalDate weekStart, int n, BigDecimal winRate, BigDecimal expectancy, BigDecimal sumR,
                       BigDecimal maxDrawdownR, int longestLosingStreak) {
    }

    /**
     * @param trades closed trades in any order, not null, no null elements, exit times or results
     * @return one entry per week with at least one trade, oldest week first
     * @throws IllegalArgumentException on a null argument, element, exit time or result
     */
    public static List<Week> of(List<ClosedTrade> trades) {
        if (trades == null) {
            throw new IllegalArgumentException("trades is required");
        }
        for (ClosedTrade t : trades) {
            if (t == null || t.exitAt() == null || t.r() == null) {
                throw new IllegalArgumentException("a trade, its exit time or its result in R is null");
            }
        }
        List<ClosedTrade> ordered = new ArrayList<>(trades);
        ordered.sort(Comparator.comparing(ClosedTrade::exitAt));
        Map<LocalDate, List<BigDecimal>> byWeek = new TreeMap<>();
        for (ClosedTrade t : ordered) {
            byWeek.computeIfAbsent(weekStart(t.exitAt()), k -> new ArrayList<>()).add(t.r());
        }
        List<Week> weeks = new ArrayList<>();
        for (Map.Entry<LocalDate, List<BigDecimal>> e : byWeek.entrySet()) {
            List<BigDecimal> rs = e.getValue();
            Expectancy x = Expectancy.of(rs);
            Drawdown d = Drawdown.of(rs);
            BigDecimal sum = rs.stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(SCALE, ROUNDING);
            weeks.add(new Week(e.getKey(), x.n(), x.winRate(), x.expectancy(), sum, d.maxDrawdownR(),
                    d.longestLosingStreak()));
        }
        return List.copyOf(weeks);
    }

    /** The Monday, in Almaty, of the ISO week {@code at} falls in. */
    static LocalDate weekStart(Instant at) {
        return at.atZone(ZONE).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }
}
