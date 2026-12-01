package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.application.review.RMultiple;
import io.github.signalbot.application.risk.AtrWindow;
import io.github.signalbot.application.risk.BuySizing;
import io.github.signalbot.application.risk.PositionSizer;
import io.github.signalbot.application.risk.SizeDecision;
import io.github.signalbot.application.risk.StopDecision;
import io.github.signalbot.application.risk.StopPolicy;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.application.trigger.TrailingPolicy;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.MarketUniverse;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The backtest engine's day loop for entries, sizing and stop exits (D-010 §2–§4). It calls the production rules and
 * copies none: {@link Ranking#top} decides, {@link StopPolicy}, {@link AtrWindow} and {@link BuySizing} size,
 * {@link ExitGuard} through {@link BarFills} exits, {@link PriceScale} converts scales, {@link RMultiple} measures.
 *
 * <p>Each trading day D (every date with an adjusted bar in {@code [start, end]}), in this order:
 * <ol>
 *   <li><b>Entry</b> of the candidate decided on the previous day, at the open of D + slippage, in adjusted prices.
 *       Stop: {@code StopPolicy.forBuy(entry, null, AtrWindow.atr(adjusted bars up to the decision day))}; none →
 *       skipped and counted. Shares: {@code BuySizing.size} on the <b>raw</b> entry and stop (adjusted ×
 *       {@code PriceScale.scale} of D) and the equity at the previous close, fx 1, no Claude quantity, nothing held,
 *       the cash before the open net of the buy fee on the most shares it buys; a rejected size is skipped and
 *       counted. The guard is armed in adjusted prices (stop only, or with {@link TrailingPolicy} when the config
 *       says so) and the entry bar's low is checked for the stop.</li>
 *   <li><b>Exits</b> of the positions entered before D: {@link BarFills#exit} on D's adjusted bar. Shares sold are
 *       {@code PriceScale.shares} of D, the price is the adjusted fill on D's raw scale, fees on raw shares and raw
 *       notional.</li>
 *   <li><b>Marking</b>: equity = cash + Σ shares × raw close (of the last bar on or before D).</li>
 *   <li><b>Decision</b> (not on the last day): {@code Ranking.top} of the universe members of D; the first candidate
 *       not already held is entered on the next day. At most one entry a day (BT-012 brings the risk limits).</li>
 * </ol>
 * Pure: no I/O, no clock. One currency (USD, fx 1).
 */
public final class Simulation {

    /** The account after the close of one day: {@code equity = cash + positionsValue}. */
    public record Day(LocalDate day, BigDecimal cash, BigDecimal positionsValue, BigDecimal equity) {
        public Day {
            Objects.requireNonNull(day, "day");
            Objects.requireNonNull(cash, "cash");
            Objects.requireNonNull(positionsValue, "positionsValue");
            Objects.requireNonNull(equity, "equity");
        }
    }

    /**
     * The outcome of a run.
     *
     * @param trades        the closed trades, in the order they closed
     * @param days          the account after every trading day
     * @param skippedNoStop candidates not entered because {@link StopPolicy} gave no usable stop
     * @param skippedSize   candidates not entered because the size was below one share
     * @param skippedNoBar  candidates not entered because they had no bar on the entry day
     * @param openAtEnd     the symbols still held after the last day
     */
    public record Result(List<BacktestTrade> trades, List<Day> days, int skippedNoStop, int skippedSize,
                         int skippedNoBar, List<String> openAtEnd) {
        public Result {
            trades = List.copyOf(trades);
            days = List.copyOf(days);
            openAtEnd = List.copyOf(openAtEnd);
        }
    }

    private record Decision(String symbol, LocalDate day) {
    }

    private record Position(String symbol, LocalDate decisionDay, LocalDate entryDay, long shares,
                            BigDecimal entry, BigDecimal stop, BigDecimal rawEntry, BigDecimal rawStop,
                            BigDecimal buyFee, BigDecimal oneR) {
    }

    private final SimulationConfig config;
    private final BuySizing sizing;

    public Simulation(SimulationConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        this.sizing = new BuySizing(new PositionSizer(config.limits()));
    }

    /**
     * @param rule     the entry rule
     * @param universe the symbols that could be traded on each day
     * @param adjusted per symbol, the split-adjusted bars, oldest first
     * @param raw      per symbol, the raw bars, oldest first
     * @param start    the first day decided on
     * @param end      the last day simulated
     * @throws IllegalArgumentException if {@code end} is before {@code start}, or a series a trade needs is missing
     */
    public Result run(EntryRule rule, MarketUniverse universe, Map<String, List<DailyBar>> adjusted,
                      Map<String, List<DailyBar>> raw, LocalDate start, LocalDate end) {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(universe, "universe");
        Objects.requireNonNull(adjusted, "adjusted");
        Objects.requireNonNull(raw, "raw");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("end " + end + " is before start " + start);
        }
        return new Run(rule, universe, adjusted, raw).simulate(calendar(adjusted, start, end));
    }

    private static List<LocalDate> calendar(Map<String, List<DailyBar>> adjusted, LocalDate start, LocalDate end) {
        TreeSet<LocalDate> days = new TreeSet<>();
        for (List<DailyBar> bars : adjusted.values()) {
            for (DailyBar bar : bars) {
                if (!bar.date().isBefore(start) && !bar.date().isAfter(end)) {
                    days.add(bar.date());
                }
            }
        }
        return List.copyOf(days);
    }

    /** The mutable state of one run. */
    private final class Run {
        private final EntryRule rule;
        private final MarketUniverse universe;
        private final Map<String, List<DailyBar>> adjustedLists;
        private final Map<String, List<DailyBar>> rawLists;
        private final Map<String, PointInTimeBars> adjusted = new TreeMap<>();
        private final Map<String, PointInTimeBars> raw = new TreeMap<>();
        private final Map<String, PriceScale> scales = new TreeMap<>();
        private final Map<String, Position> open = new TreeMap<>();
        private final ExitGuard guard = new ExitGuard();
        private final List<BacktestTrade> trades = new ArrayList<>();
        private final List<Day> days = new ArrayList<>();
        private BigDecimal cash = config.startEquity();
        private BigDecimal equity = config.startEquity();
        private int skippedNoStop;
        private int skippedSize;
        private int skippedNoBar;

        Run(EntryRule rule, MarketUniverse universe, Map<String, List<DailyBar>> adjusted,
            Map<String, List<DailyBar>> raw) {
            this.rule = rule;
            this.universe = universe;
            this.adjustedLists = adjusted;
            this.rawLists = raw;
            adjusted.forEach((symbol, bars) -> this.adjusted.put(symbol, new PointInTimeBars(bars)));
            raw.forEach((symbol, bars) -> this.raw.put(symbol, new PointInTimeBars(bars)));
        }

        Result simulate(List<LocalDate> calendar) {
            Decision pending = null;
            for (int i = 0; i < calendar.size(); i++) {
                LocalDate day = calendar.get(i);
                String enteredToday = pending == null ? null : enter(pending, day);
                for (Position position : List.copyOf(open.values())) {
                    if (!position.symbol().equals(enteredToday)) {
                        barOn(adjusted, position.symbol(), day).flatMap(bar ->
                                        BarFills.exit(guard, position.symbol(), bar, false))
                                .ifPresent(fill -> close(position, day, fill));
                    }
                }
                mark(day);
                pending = i + 1 < calendar.size() ? decide(day) : null;
            }
            return new Result(trades, days, skippedNoStop, skippedSize, skippedNoBar, List.copyOf(open.keySet()));
        }

        /** @return the symbol entered, or null when the candidate was skipped */
        private String enter(Decision decision, LocalDate day) {
            String symbol = decision.symbol();
            Optional<DailyBar> bar = barOn(adjusted, symbol, day);
            if (bar.isEmpty()) {
                skippedNoBar++;
                return null;
            }
            BigDecimal entry = bar.get().open().multiply(config.entryFactor());
            Optional<BigDecimal> atr = AtrWindow.atr(adjusted.get(symbol).view(decision.day()).bars());
            Optional<StopDecision> stopDecision = StopPolicy.forBuy(entry, null, atr);
            if (stopDecision.isEmpty()) {
                skippedNoStop++;
                return null;
            }
            BigDecimal stop = stopDecision.get().stop();
            PriceScale scale = scale(symbol);
            BigDecimal rawEntry = scale.raw(entry, day);
            BigDecimal rawStop = scale.raw(stop, day);
            SizeDecision size = sizing.size(equity, rawEntry, rawStop, BigDecimal.ONE, null, BigDecimal.ZERO,
                    config.limits().maxSingleSymbolPct(), cashNetOfBuyFee(rawEntry), config.fees());
            if (size.rejected()) {
                skippedSize++;
                return null;
            }
            BigDecimal shares = BigDecimal.valueOf(size.quantity());
            BigDecimal cost = rawEntry.multiply(shares);
            BigDecimal buyFee = config.fees().feeKzt(shares, cost);
            cash = cash.subtract(cost).subtract(buyFee);

            Optional<TrailingLevels> trailing = config.trailing()
                    ? TrailingPolicy.forFill(entry, stop, atr.get())
                    : Optional.empty();
            if (trailing.isPresent()) {
                guard.armTrailing(symbol, stop, trailing.get());
            } else {
                guard.arm(symbol, stop, null);
            }
            Position position = new Position(symbol, decision.day(), day, size.quantity(), entry, stop, rawEntry,
                    rawStop, buyFee, size.riskKzt());
            open.put(symbol, position);
            BarFills.exit(guard, symbol, bar.get(), true).ifPresent(fill -> close(position, day, fill));
            return symbol;
        }

        /**
         * The cash {@link BuySizing} may spend: {@code BuySizing} bounds the shares by {@code floor(cash / price)}
         * and leaves out the buy fee, so the cash is taken net of the fee on the most shares it could buy. A fee
         * that does not fall as quantity and notional grow is then never above that estimate, and a buy never costs
         * more than the cash (Backlog run, BT-011 (7)).
         */
        private BigDecimal cashNetOfBuyFee(BigDecimal rawEntry) {
            if (cash.signum() <= 0) {
                return cash;
            }
            BigDecimal most = cash.divide(rawEntry, 0, RoundingMode.FLOOR);
            return cash.subtract(config.fees().feeKzt(most, rawEntry.multiply(most)));
        }

        private void close(Position position, LocalDate day, BarFills.Fill fill) {
            PriceScale scale = scale(position.symbol());
            long sharesNow = scale.shares(position.shares(), position.entryDay(), day);
            BigDecimal sold = BigDecimal.valueOf(sharesNow);
            BigDecimal rawExit = scale.raw(fill.price(), day);
            BigDecimal proceeds = rawExit.multiply(sold);
            BigDecimal sellFee = config.fees().feeKzt(sold, proceeds);
            BigDecimal realized = proceeds.subtract(position.rawEntry().multiply(BigDecimal.valueOf(position.shares())));
            // the whole position is sold: sold and bought quantities are the same holding, so the whole buy fee counts
            BigDecimal net = RMultiple.netResultKzt(realized, sellFee, position.buyFee(), sold, sold);
            BigDecimal r = RMultiple.of(net, position.oneR())
                    .orElseThrow(() -> new IllegalStateException("no 1R for " + position.symbol()));
            cash = cash.add(proceeds).subtract(sellFee);
            guard.disarm(position.symbol());
            open.remove(position.symbol());
            trades.add(new BacktestTrade(position.symbol(), position.decisionDay(), position.entryDay(), day,
                    fill.type(), position.shares(), sharesNow, position.entry(), position.stop(), fill.price(),
                    position.rawEntry(), position.rawStop(), rawExit, position.buyFee().add(sellFee), net,
                    position.oneR(), r));
        }

        private void mark(LocalDate day) {
            BigDecimal value = BigDecimal.ZERO;
            for (Position position : open.values()) {
                List<DailyBar> seen = raw.get(position.symbol()).view(day).bars();
                DailyBar last = seen.get(seen.size() - 1);
                long shares = scale(position.symbol()).shares(position.shares(), position.entryDay(), last.date());
                value = value.add(last.close().multiply(BigDecimal.valueOf(shares)));
            }
            equity = cash.add(value);
            days.add(new Day(day, cash, value, equity));
        }

        private Decision decide(LocalDate day) {
            List<Candidate> top = Ranking.top(rule, universe.symbolsOn(day), adjusted, raw, day, open.size() + 1);
            for (Candidate candidate : top) {
                if (!open.containsKey(candidate.symbol())) {
                    return new Decision(candidate.symbol(), day);
                }
            }
            return null;
        }

        private PriceScale scale(String symbol) {
            return scales.computeIfAbsent(symbol, s -> {
                List<DailyBar> adjustedBars = adjustedLists.get(s);
                List<DailyBar> rawBars = rawLists.get(s);
                if (adjustedBars == null || rawBars == null) {
                    throw new IllegalArgumentException(s + " needs both an adjusted and a raw series");
                }
                return new PriceScale(adjustedBars, rawBars);
            });
        }
    }

    private static Optional<DailyBar> barOn(Map<String, PointInTimeBars> series, String symbol, LocalDate day) {
        PointInTimeBars bars = series.get(symbol);
        if (bars == null) {
            return Optional.empty();
        }
        List<DailyBar> seen = bars.view(day).bars();
        if (seen.isEmpty() || !seen.get(seen.size() - 1).date().equals(day)) {
            return Optional.empty();
        }
        return Optional.of(seen.get(seen.size() - 1));
    }
}
