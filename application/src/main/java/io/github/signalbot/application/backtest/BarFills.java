package io.github.signalbot.application.backtest;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The exit fill of one daily bar in the backtest (D-010 §3). Pure; the exit rules stay in {@link ExitGuard}, this
 * class only orders the prices of the bar and picks the fill price.
 *
 * <p>The bar is the <b>split-adjusted</b> bar (D-010 §4); the guard is armed in adjusted prices too. Its prices are
 * fed to {@link ExitGuard#onPrice} as open, low, high, close — the low before the high, so when a stop and a
 * trailing exit could both happen inside one bar the stop (the worse) counts. The first exit is the fill:
 * <ul>
 *   <li>fired by the open → fills at the open (a gap through a level fills at the open, not at the level);</li>
 *   <li>fired inside the bar (low, high or close) → fills at the level the guard reports
 *       ({@link ExitSignal#level()}: the stop, the take-profit, or {@code best − offset} for a trailing exit);</li>
 *   <li>then {@link #SLIPPAGE_BPS} adverse slippage: a long exit sells, so the price is lowered.</li>
 * </ul>
 * On the entry bar only the low is fed and only a stop may fire; any other signal of that day is ignored.
 */
public final class BarFills {

    /** Slippage per side in basis points (D-010 §3, starting value). */
    public static final int SLIPPAGE_BPS = 10;

    private static final BigDecimal SELL_FACTOR =
            BigDecimal.ONE.subtract(BigDecimal.valueOf(SLIPPAGE_BPS).movePointLeft(4));

    /** An exit fill: the guard's exit type and the fill price after slippage, in adjusted prices. */
    public record Fill(ExitType type, BigDecimal price) {
        public Fill {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(price, "price");
        }
    }

    /**
     * What an exit sold through a stop-limit order came to (D-012).
     *
     * @param type  the guard's exit type
     * @param price the fill price after slippage in adjusted prices, or empty when the order fired and was not filled
     *              that day (the price had gapped below its limit and did not come back)
     */
    public record LimitExit(ExitType type, Optional<BigDecimal> price) {
        public LimitExit {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(price, "price");
        }
    }

    /** The first exit signal of a bar and where it fired. */
    private record Fired(ExitSignal signal, boolean atOpen) {
    }

    private BarFills() {
    }

    /**
     * Feeds one adjusted bar to the guard and returns the first exit it fires, or empty when none fires.
     *
     * @param guard    the guard armed for the symbol (its state advances, e.g. the trailing best price)
     * @param symbol   the held symbol
     * @param bar      the split-adjusted bar of the day
     * @param entryBar {@code true} on the bar whose open was the entry: only the low is checked, only for a stop
     */
    public static Optional<Fill> exit(ExitGuard guard, String symbol, DailyBar bar, boolean entryBar) {
        return fired(guard, symbol, bar, entryBar)
                .map(f -> new Fill(f.signal().type(), sell(f.atOpen() ? bar.open() : f.signal().level())));
    }

    /**
     * {@link #exit} when the exit is a stop-limit order: once the level is reached a sell order with the limit
     * {@code level × (1 − limitPct)} is sent, good for that day (D-012).
     * <ul>
     *   <li>price at the trigger at or above the limit → filled as in {@link #exit}, never below the limit;</li>
     *   <li>the open is below the limit (a gap) → the order rests: filled at the limit when the day's high goes above
     *       it, otherwise not filled that day.</li>
     * </ul>
     *
     * @param limitPct how far the limit is below the level, as a fraction of the level, in {@code [0, 1)}
     */
    public static Optional<LimitExit> limitExit(ExitGuard guard, String symbol, DailyBar bar, boolean entryBar,
                                                BigDecimal limitPct) {
        Objects.requireNonNull(limitPct, "limitPct");
        return fired(guard, symbol, bar, entryBar).map(f -> {
            BigDecimal limit = f.signal().level().multiply(BigDecimal.ONE.subtract(limitPct));
            BigDecimal market = f.atOpen() ? bar.open() : f.signal().level();
            if (market.compareTo(limit) >= 0) {
                return new LimitExit(f.signal().type(), Optional.of(sell(market).max(limit)));
            }
            return new LimitExit(f.signal().type(),
                    bar.high().compareTo(limit) > 0 ? Optional.of(limit) : Optional.empty());
        });
    }

    /** @return {@code price} less the slippage of a sell */
    static BigDecimal sell(BigDecimal price) {
        return price.multiply(SELL_FACTOR);
    }

    private static Optional<Fired> fired(ExitGuard guard, String symbol, DailyBar bar, boolean entryBar) {
        Objects.requireNonNull(guard, "guard");
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(bar, "bar");
        if (entryBar) {
            return guard.onPrice(symbol, bar.low())
                    .filter(s -> s.type() == ExitType.EXIT_STOP)
                    .map(s -> new Fired(s, false));
        }
        Optional<ExitSignal> atOpen = guard.onPrice(symbol, bar.open());
        if (atOpen.isPresent()) {
            return Optional.of(new Fired(atOpen.get(), true));
        }
        for (BigDecimal price : List.of(bar.low(), bar.high(), bar.close())) {
            Optional<ExitSignal> signal = guard.onPrice(symbol, price);
            if (signal.isPresent()) {
                return Optional.of(new Fired(signal.get(), false));
            }
        }
        return Optional.empty();
    }
}
