package io.github.signalbot.application.risk;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/**
 * The stop rule of D-002: Claude's stop is accepted when its distance below the entry is within
 * {@code [MIN_ATR, MAX_ATR] × ATR}; otherwise (missing, too tight, too wide, at or above the entry) it is replaced by
 * {@code entry − K × ATR}. Pure: no I/O, no state. The one place the stop rule lives.
 */
public final class StopPolicy {

    /** Multiple of ATR for the replacement stop. Starting value, D-002/D-005: never tuned by hand. */
    static final BigDecimal K = new BigDecimal("2");
    /** Tightest accepted distance of Claude's stop, in ATR. Starting value, D-002/D-005: never tuned by hand. */
    static final BigDecimal MIN_ATR = new BigDecimal("1.5");
    /** Widest accepted distance of Claude's stop, in ATR. Starting value, D-002/D-005: never tuned by hand. */
    static final BigDecimal MAX_ATR = new BigDecimal("3");

    private StopPolicy() {
    }

    /**
     * The stop rule as one sentence for Claude's system prompt, built from {@link #MIN_ATR}, {@link #MAX_ATR} and
     * {@link #K}, so the prompt never repeats the numbers by hand: today
     * {@code "For a BUY the stop must be 1.5-3 ATR below entry; otherwise code replaces it with entry - 2 ATR."}
     *
     * @return the band sentence, without a leading bullet or trailing newline
     */
    public static String describe() {
        return "For a BUY the stop must be " + MIN_ATR.toPlainString() + "-" + MAX_ATR.toPlainString()
                + " ATR below entry; otherwise code replaces it with entry - " + K.toPlainString() + " ATR.";
    }

    /**
     * Decides the stop of a BUY.
     *
     * @param entry      the entry price
     * @param claudeStop Claude's stop, or {@code null} when it gave none
     * @param atr        ATR(14) of the instrument; empty when there is none
     * @return the decision, or empty when there is no usable stop: either no usable ATR (empty, zero or negative) —
     *         the caller rejects the BUY with "no ATR" (D-002, no silent fallback) — or the ATR stop
     *         {@code entry − K × ATR} is at or below zero (D-007) — the caller rejects the BUY with "no usable stop".
     *         A Claude stop at or below zero is never accepted; it is replaced like any unusable stop (D-007).
     */
    public static Optional<StopDecision> forBuy(BigDecimal entry, BigDecimal claudeStop, Optional<BigDecimal> atr) {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(atr, "atr");
        if (atr.isEmpty() || atr.get().signum() <= 0) {
            return Optional.empty();
        }
        BigDecimal atrValue = atr.get();
        if (claudeStop != null && claudeStop.signum() > 0 && withinBand(entry.subtract(claudeStop), atrValue)) {
            return Optional.of(new StopDecision(claudeStop, StopSource.CLAUDE, claudeStop, atrValue));
        }
        BigDecimal atrStop = entry.subtract(K.multiply(atrValue));
        if (atrStop.signum() <= 0) {
            return Optional.empty();
        }
        return Optional.of(new StopDecision(atrStop, StopSource.ATR, claudeStop, atrValue));
    }

    private static boolean withinBand(BigDecimal distance, BigDecimal atr) {
        return distance.signum() > 0
                && distance.compareTo(MIN_ATR.multiply(atr)) >= 0
                && distance.compareTo(MAX_ATR.multiply(atr)) <= 0;
    }
}
