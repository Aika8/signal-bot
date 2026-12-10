package io.github.signalbot.application.review;

import io.github.signalbot.domain.model.Action;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Closed positions of the paper trade log, the "trades" of the expectancy (AUTO-20261206-10). A position is the run
 * of fills of one symbol from the first BUY until the held quantity returns to 0; its result in R is the sum of its
 * SELLs' results (each SELL is measured against the whole position's 1R, so the parts add up to the whole).
 *
 * <ul>
 *   <li>Fills are walked in the given order; per symbol BUY quantities are added and SELL quantities subtracted.</li>
 *   <li>When the held quantity reaches 0 or less, the position closes: if all its SELLs have a result in R, their
 *       sum (scale 4, {@link RoundingMode#HALF_UP}) is added to {@link #results()}, otherwise one is counted in
 *       {@link #withoutR()}. A SELL with nothing tracked as held therefore closes a position on its own.</li>
 *   <li>Positions still open count in neither. HOLD fills are ignored.</li>
 * </ul>
 *
 * @param results  results in R of the closed positions, in closing order
 * @param withoutR closed positions with at least one SELL without a result in R
 */
public record ClosedPositions(List<BigDecimal> results, long withoutR) {

    private static final int SCALE = 4;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    /** One paper trade: {@code resultR} is null for a BUY and for a SELL without a usable 1R. */
    public record Fill(String symbol, Action action, BigDecimal quantity, BigDecimal resultR) {
    }

    public ClosedPositions {
        results = List.copyOf(results);
    }

    /**
     * @param fills the paper trades, oldest first, not null, no null elements, symbol, action or quantity
     * @throws IllegalArgumentException on a null argument, element, symbol, action or quantity
     */
    public static ClosedPositions of(List<Fill> fills) {
        if (fills == null) {
            throw new IllegalArgumentException("fills is required");
        }
        Map<String, Open> open = new HashMap<>();
        List<BigDecimal> results = new ArrayList<>();
        long withoutR = 0;
        for (Fill f : fills) {
            if (f == null || f.symbol() == null || f.action() == null || f.quantity() == null) {
                throw new IllegalArgumentException("a fill, its symbol, action or quantity is null");
            }
            if (f.action() == Action.HOLD) {
                continue;
            }
            Open position = open.computeIfAbsent(f.symbol(), s -> new Open());
            if (f.action() == Action.BUY) {
                position.held = position.held.add(f.quantity());
                continue;
            }
            position.held = position.held.subtract(f.quantity());
            if (f.resultR() == null) {
                position.missingR = true;
            } else {
                position.sumR = position.sumR.add(f.resultR());
            }
            if (position.held.signum() <= 0) {
                if (position.missingR) {
                    withoutR++;
                } else {
                    results.add(position.sumR.setScale(SCALE, ROUNDING));
                }
                open.remove(f.symbol());
            }
        }
        return new ClosedPositions(results, withoutR);
    }

    private static final class Open {
        private BigDecimal held = BigDecimal.ZERO;
        private BigDecimal sumR = BigDecimal.ZERO;
        private boolean missingR;
    }
}
