package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.PointInTimeBars;
import io.github.signalbot.application.review.RMultiple;
import io.github.signalbot.application.risk.AtrWindow;
import io.github.signalbot.application.risk.BuySizing;
import io.github.signalbot.application.risk.EarningsBlackout;
import io.github.signalbot.application.risk.PositionSizer;
import io.github.signalbot.application.risk.RejectionReason;
import io.github.signalbot.application.risk.RiskContext;
import io.github.signalbot.application.risk.RiskDecision;
import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.SizeDecision;
import io.github.signalbot.application.risk.StopDecision;
import io.github.signalbot.application.risk.StopPolicy;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.application.trigger.TrailingPolicy;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.EarningsEvent;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.MarketUniverse;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The backtest engine's day loop for entries, sizing and stop exits (D-010 §2–§4). It calls the production rules and
 * copies none: {@link Ranking#top} decides, {@link StopPolicy}, {@link AtrWindow} and {@link BuySizing} size,
 * {@link ExitGuard} through {@link BarFills} exits, {@link PriceScale} converts scales, {@link RMultiple} measures,
 * {@link EarningsBlackout} and {@link RiskLimitEvaluator} filter.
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
 *   <li><b>Cash in lieu</b>: a held position whose {@code PriceScale.shares} of D is 0 (a big reverse split) is
 *       closed at D's raw close × {@code PriceScale.exactShares}, no sell fee ({@code BacktestTrade.cashInLieu}). A
 *       held position without a bar for {@link #ENDED_AFTER_SESSIONS} trading days in a row (delisted or acquired) is
 *       closed the same way at its last close (D-012).</li>
 *   <li><b>Exits</b> of the positions entered before D: {@link BarFills#exit} on D's adjusted bar. Shares sold are
 *       {@code PriceScale.shares} of D, the price is the adjusted fill on D's raw scale, fees on raw shares and raw
 *       notional. With {@code SimulationConfig.exitLimitPct} the exit is a stop-limit order, and one the day did not
 *       fill sells at the open of the symbol's next bar (D-012).</li>
 *   <li><b>Marking</b>: equity = cash + Σ shares × raw close (of the last bar on or before D).</li>
 *   <li><b>Decision</b> (not on the last day): {@code Ranking.top} of the universe members of D; the first candidate
 *       not already held is entered on the next day, unless, as in the live BUY path, {@link EarningsBlackout}
 *       blocks it on D (only with earnings data) or {@link RiskLimitEvaluator#evaluate} rejects a BUY of it with a
 *       {@link RiskContext} of the account after D's close: trades on D (entries and exits), the positions open
 *       after D's exits, and D's daily P&amp;L as in the live path: gross realised result (before fees) of the
 *       trades closed on D ÷ the marked equity after D's close. A blocked candidate is skipped and counted, and no other candidate is tried that day. At most one
 *       entry a day.</li>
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
     * @param skippedRisk   candidates not entered because {@link RiskLimitEvaluator} rejected them, by the limit
     * @param skippedEarnings candidates not entered because of the earnings blackout (D-006)
     * @param earningsBlackout whether the earnings blackout was applied: {@link #BLACKOUT_NOT_APPLIED} without
     *                      earnings data, otherwise {@link #BLACKOUT_APPLIED}
     */
    public record Result(List<BacktestTrade> trades, List<Day> days, int skippedNoStop, int skippedSize,
                         int skippedNoBar, List<String> openAtEnd, Map<RejectionReason, Integer> skippedRisk,
                         int skippedEarnings, String earningsBlackout) {
        public Result {
            trades = List.copyOf(trades);
            days = List.copyOf(days);
            openAtEnd = List.copyOf(openAtEnd);
            skippedRisk = Map.copyOf(skippedRisk);
            Objects.requireNonNull(earningsBlackout, "earningsBlackout");
        }
    }

    /** {@link Result#earningsBlackout()} of a run without earnings data. */
    public static final String BLACKOUT_NOT_APPLIED = "earnings blackout: not applied (no data)";
    /** {@link Result#earningsBlackout()} of a run with earnings data. */
    public static final String BLACKOUT_APPLIED = "earnings blackout: applied ("
            + SimulationConfig.EARNINGS_BLACKOUT_TRADING_DAYS + " trading days)";

    /** Trading days in a row without a bar after which a held symbol counts as delisted (D-012, assumption). */
    public static final int ENDED_AFTER_SESSIONS = 20;

    private record Decision(String symbol, LocalDate day) {
    }

    private record Position(String symbol, LocalDate decisionDay, LocalDate entryDay, long shares,
                            BigDecimal entry, BigDecimal stop, BigDecimal rawEntry, BigDecimal rawStop,
                            BigDecimal buyFee, BigDecimal oneR) {
    }

    private final SimulationConfig config;
    private final BuySizing sizing;
    private final RiskLimitEvaluator limits;
    private final Predicate<PointInTimeBars.BarView> liquidity;

    public Simulation(SimulationConfig config) {
        this(config, LiquidityFilter::passes);
    }

    /** @param liquidity the liquidity test of the universe members instead of {@link LiquidityFilter#passes} */
    public Simulation(SimulationConfig config, Predicate<PointInTimeBars.BarView> liquidity) {
        this.config = Objects.requireNonNull(config, "config");
        this.liquidity = Objects.requireNonNull(liquidity, "liquidity");
        this.sizing = new BuySizing(new PositionSizer(config.limits()));
        this.limits = new RiskLimitEvaluator(config.limits());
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
        /** Fired stop-limit exits the day did not fill: sold at the open of the symbol's next bar. */
        private final Map<String, ExitType> unfilledExits = new TreeMap<>();
        /** Trading days in a row a held symbol has had no bar. */
        private final Map<String, Integer> sessionsWithoutBar = new TreeMap<>();
        /** The last calendar month the broker's monthly cost was taken for. */
        private YearMonth paidMonth;
        private final List<BacktestTrade> trades = new ArrayList<>();
        private final List<Day> days = new ArrayList<>();
        private BigDecimal cash = config.startEquity();
        private BigDecimal equity = config.startEquity();
        private int skippedNoStop;
        private int skippedSize;
        private int skippedNoBar;
        private final Map<RejectionReason, Integer> skippedRisk = new EnumMap<>(RejectionReason.class);
        private int skippedEarnings;
        /** Entries and exits on the current day. */
        private int tradesToday;
        /**
         * Gross realised results (proceeds − raw entry × shares bought, before fees) of the trades closed on the
         * current day: what the live ledger books as realised P&amp;L.
         */
        private BigDecimal realizedGrossToday = BigDecimal.ZERO;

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
                tradesToday = 0;
                realizedGrossToday = BigDecimal.ZERO;
                payMonthlyCost(day);
                String enteredToday = pending == null ? null : enter(pending, day);
                for (Position position : List.copyOf(open.values())) {
                    payOutIfBelowOneShare(position, day);
                }
                for (Position position : List.copyOf(open.values())) {
                    payOutIfSeriesEnded(position, day);
                }
                for (Position position : List.copyOf(open.values())) {
                    if (!position.symbol().equals(enteredToday)) {
                        barOn(adjusted, position.symbol(), day).ifPresent(bar -> exit(position, day, bar, false));
                    }
                }
                mark(day);
                pending = i + 1 < calendar.size() ? decide(day) : null;
            }
            return new Result(trades, days, skippedNoStop, skippedSize, skippedNoBar, List.copyOf(open.keySet()),
                    skippedRisk, skippedEarnings,
                    config.earnings() == null ? BLACKOUT_NOT_APPLIED : BLACKOUT_APPLIED);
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
            tradesToday++;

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
            unfilledExits.remove(symbol); // left by an earlier position in the symbol
            sessionsWithoutBar.remove(symbol);
            exit(position, day, bar.get(), true);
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
            tradesToday++;
            realizedGrossToday = realizedGrossToday.add(realized);
            guard.disarm(position.symbol());
            open.remove(position.symbol());
            trades.add(new BacktestTrade(position.symbol(), position.decisionDay(), position.entryDay(), day,
                    fill.type(), position.shares(), sharesNow, position.entry(), position.stop(), fill.price(),
                    position.rawEntry(), position.rawStop(), rawExit, position.buyFee().add(sellFee), net,
                    position.oneR(), r));
        }

        /**
         * Closes a position whose shares round to 0 on {@code day} (a big reverse split) as cash in lieu: proceeds
         * = the day's raw close × the exact fractional shares, no sell fee; R as in {@link #close} (Backlog run,
         * AUTO-20261215-9). Nothing happens on a day the symbol has no bar in either series.
         */
        private void payOutIfBelowOneShare(Position position, LocalDate day) {
            String symbol = position.symbol();
            Optional<DailyBar> adjustedBar = barOn(adjusted, symbol, day);
            Optional<DailyBar> rawBar = barOn(raw, symbol, day);
            if (adjustedBar.isEmpty() || rawBar.isEmpty()) {
                return;
            }
            PriceScale scale = scale(symbol);
            if (scale.shares(position.shares(), position.entryDay(), day) != 0) {
                return;
            }
            payOut(position, day, scale.exactShares(position.shares(), position.entryDay(), day), 0,
                    adjustedBar.get().close(), rawBar.get().close());
        }

        /**
         * Closes a position whose symbol has had no bar for {@link #ENDED_AFTER_SESSIONS} trading days in a row
         * (delisted or acquired) at its last close, no sell fee (D-012); otherwise it would hold one of the few
         * position slots to the end of the run. Only bars up to {@code day} are read: a shorter gap waits for the next
         * bar, and whether more bars come is not known.
         */
        private void payOutIfSeriesEnded(Position position, LocalDate day) {
            String symbol = position.symbol();
            if (barOn(adjusted, symbol, day).isPresent()) {
                sessionsWithoutBar.remove(symbol);
                return;
            }
            if (sessionsWithoutBar.merge(symbol, 1, Integer::sum) < ENDED_AFTER_SESSIONS) {
                return;
            }
            List<DailyBar> adjustedSeen = adjusted.get(symbol).view(day).bars();
            List<DailyBar> rawSeen = raw.get(symbol).view(day).bars();
            DailyBar last = rawSeen.get(rawSeen.size() - 1);
            long held = scale(symbol).shares(position.shares(), position.entryDay(), last.date());
            payOut(position, day, BigDecimal.valueOf(held), held, adjustedSeen.get(adjustedSeen.size() - 1).close(),
                    last.close());
        }

        /** Books a position closed without a sell order: {@code rawExit × shares}, no sell fee, no guard exit. */
        private void payOut(Position position, LocalDate day, BigDecimal shares, long sharesAtExit, BigDecimal exit,
                            BigDecimal rawExit) {
            String symbol = position.symbol();
            BigDecimal proceeds = rawExit.multiply(shares);
            BigDecimal realized = proceeds.subtract(position.rawEntry().multiply(BigDecimal.valueOf(position.shares())));
            // the whole holding is paid out: sold and bought quantities are the same, the whole buy fee counts
            BigDecimal net = RMultiple.netResultKzt(realized, BigDecimal.ZERO, position.buyFee(), shares, shares);
            BigDecimal r = RMultiple.of(net, position.oneR())
                    .orElseThrow(() -> new IllegalStateException("no 1R for " + symbol));
            cash = cash.add(proceeds);
            tradesToday++;
            realizedGrossToday = realizedGrossToday.add(realized);
            guard.disarm(symbol);
            open.remove(symbol);
            trades.add(new BacktestTrade(symbol, position.decisionDay(), position.entryDay(), day, null,
                    position.shares(), sharesAtExit, position.entry(), position.stop(), exit,
                    position.rawEntry(), position.rawStop(), rawExit, position.buyFee(), net, position.oneR(), r,
                    true));
        }

        /** The exit of a held position on its bar of {@code day}, at the market or as a stop-limit order (D-012). */
        private void exit(Position position, LocalDate day, DailyBar bar, boolean entryBar) {
            String symbol = position.symbol();
            ExitType unfilled = unfilledExits.get(symbol);
            if (unfilled != null) {
                close(position, day, new BarFills.Fill(unfilled, BarFills.sell(bar.open())));
                return;
            }
            if (config.exitLimitPct() == null) {
                BarFills.exit(guard, symbol, bar, entryBar).ifPresent(fill -> close(position, day, fill));
                return;
            }
            BarFills.limitExit(guard, symbol, bar, entryBar, config.exitLimitPct()).ifPresent(exit ->
                    exit.price().ifPresentOrElse(price -> close(position, day, new BarFills.Fill(exit.type(), price)),
                            () -> unfilledExits.put(symbol, exit.type())));
        }

        /** Takes the broker's monthly cost from the cash on the first trading day of each calendar month (D-012). */
        private void payMonthlyCost(LocalDate day) {
            YearMonth month = YearMonth.from(day);
            if (!month.equals(paidMonth)) {
                paidMonth = month;
                cash = cash.subtract(config.monthlyCost());
            }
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
            if (equity.signum() <= 0) {
                return null; // nothing left to size against: the monthly cost ate the account
            }
            List<Candidate> top = Ranking.top(rule, universe.symbolsOn(day), adjusted, raw, day, open.size() + 1,
                    liquidity);
            for (Candidate candidate : top) {
                if (!open.containsKey(candidate.symbol())) {
                    return allowed(candidate.symbol(), day) ? new Decision(candidate.symbol(), day) : null;
                }
            }
            return null;
        }

        /** The live BUY path's filters: the earnings blackout first, then the risk limits (D-006, D-010 §2). */
        private boolean allowed(String symbol, LocalDate day) {
            if (config.earnings() != null) {
                List<EarningsEvent> events = config.earnings().getOrDefault(symbol, List.of());
                if (EarningsBlackout.blocks(day, events, SimulationConfig.EARNINGS_BLACKOUT_TRADING_DAYS)
                        .isPresent()) {
                    skippedEarnings++;
                    return false;
                }
            }
            RiskDecision decision = limits.evaluate(buy(symbol), riskContext(day));
            if (!decision.allowed()) {
                skippedRisk.merge(decision.reason(), 1, Integer::sum);
                return false;
            }
            return true;
        }

        /**
         * The simulated account after D's close, for a BUY of a symbol not held. The size is not known before the
         * entry, so the notional is zero (the concentration cap sizes, it does not reject, D-003). The daily P&amp;L
         * is as in the live path: gross realised ÷ current equity, i.e. the realised result before fees of the trades
         * closed on D ÷ the marked equity after D's close (the live ledger's realised P&amp;L ÷ the portfolio's
         * total value now).
         */
        private RiskContext riskContext(LocalDate day) {
            BigDecimal dailyPnlPct = equity.signum() > 0
                    ? realizedGrossToday.divide(equity, 6, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            return new RiskContext(tradesToday, open.size(), false, null, equity, BigDecimal.ZERO,
                    BigDecimal.ZERO, dailyPnlPct, day.atStartOfDay(ZoneOffset.UTC).toInstant(), false);
        }

        private static Verdict buy(String symbol) {
            return new Verdict(symbol, Action.BUY, BigDecimal.ZERO, null, null, null, 1.0, "backtest entry", null);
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
