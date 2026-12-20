package io.github.signalbot.execution;

import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * The one copy of the rule "the stop is never moved down after entry" (D-002, README) for a BUY of a symbol that
 * may already be held: the stored guard's stop is kept when it is higher than the new stop, or when the new stop is
 * missing (a missing stop counts as lower). Used by the fill ({@link ExecutionService}) and by the BUY prompt, so the
 * operator confirms the stop the guard will watch.
 */
public final class StopNeverLowered {

    private StopNeverLowered() {
    }

    /**
     * The held position's stop that replaces {@code newStop}, or empty when {@code newStop} is armed as it is.
     *
     * @param symbol  the BUY's symbol
     * @param newStop the execution's stop; may be {@code null}
     * @param guards  the stored guards of a held position ({@code PositionGuardStore.findAllGuards()}); a row
     *                does not prove the symbol is held, so a caller that can tell passes an empty list when no
     *                shares are held (AUTO-20261220-12)
     */
    public static Optional<BigDecimal> keptStop(String symbol, BigDecimal newStop, List<StoredGuard> guards) {
        return guards.stream()
                .filter(g -> symbol.equals(g.secCode()))
                .map(StoredGuard::stop)
                .filter(stored -> stored != null && (newStop == null || stored.compareTo(newStop) > 0))
                .findFirst();
    }

    /** The stop that will be armed for a BUY of {@code symbol}: the kept stop, else {@code newStop}. */
    public static BigDecimal stopToArm(String symbol, BigDecimal newStop, List<StoredGuard> guards) {
        return keptStop(symbol, newStop, guards).orElse(newStop);
    }
}
