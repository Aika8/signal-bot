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
        Objects.requireNonNull(guard, "guard");
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(bar, "bar");
        if (entryBar) {
            return guard.onPrice(symbol, bar.low())
                    .filter(s -> s.type() == ExitType.EXIT_STOP)
                    .map(s -> fill(s, s.level()));
        }
        Optional<ExitSignal> atOpen = guard.onPrice(symbol, bar.open());
        if (atOpen.isPresent()) {
            return Optional.of(fill(atOpen.get(), bar.open()));
        }
        for (BigDecimal price : List.of(bar.low(), bar.high(), bar.close())) {
            Optional<ExitSignal> signal = guard.onPrice(symbol, price);
            if (signal.isPresent()) {
                return Optional.of(fill(signal.get(), signal.get().level()));
            }
        }
        return Optional.empty();
    }

    private static Fill fill(ExitSignal signal, BigDecimal price) {
        return new Fill(signal.type(), price.multiply(SELL_FACTOR));
    }
}
