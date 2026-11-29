package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the T1 price-move trigger at the edge of its threshold. Every price is derived from
 * {@link TriggerSettings#priceMovePct()}, so the test follows the threshold rather than a literal.
 */
class TriggerEdgeTest {

    private static final Instant T0 = Instant.parse("2026-10-23T15:00:00Z");
    private static final Instant WITHIN = T0.plus(Duration.ofMinutes(5));
    private static final BigDecimal REF = new BigDecimal("100");
    private static final BigDecimal CENT = new BigDecimal("0.01");

    // Same values as application.yml (trigger.price-move-pct / price-window).
    private static final TriggerSettings SETTINGS =
            new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15));

    private static BigDecimal threshold() {
        return SETTINGS.priceMovePct();
    }

    private static BigDecimal up(BigDecimal ref) {
        return ref.multiply(BigDecimal.ONE.add(threshold()));
    }

    private static BigDecimal down(BigDecimal ref) {
        return ref.multiply(BigDecimal.ONE.subtract(threshold()));
    }

    private static Optional<TriggerSignal> tickFrom(BigDecimal ref, BigDecimal price) {
        TriggerEvaluator e = new TriggerEvaluator(SETTINGS);
        e.setReferencePrice("AAPL", ref, T0);
        return e.onPriceTick("AAPL", price, WITHIN);
    }

    @Test
    void riseOfExactlyTheThresholdFires() {
        Optional<TriggerSignal> s = tickFrom(REF, up(REF));
        assertTrue(s.isPresent());
        assertEquals(TriggerType.PRICE_MOVE, s.get().type());
        assertEquals("price moved 3.00% within 15m", s.get().reason());
    }

    @Test
    void riseJustBelowTheThresholdDoesNotFire() {
        assertTrue(tickFrom(REF, up(REF).subtract(CENT)).isEmpty());
    }

    @Test
    void riseJustAboveTheThresholdFires() {
        assertTrue(tickFrom(REF, up(REF).add(CENT)).isPresent());
    }

    @Test
    void fallOfExactlyTheThresholdFires() {
        Optional<TriggerSignal> s = tickFrom(REF, down(REF));
        assertTrue(s.isPresent());
        assertEquals("price moved 3.00% within 15m", s.get().reason());
    }

    @Test
    void fallJustBelowTheThresholdDoesNotFire() {
        assertTrue(tickFrom(REF, down(REF).add(CENT)).isEmpty());
    }

    @Test
    void fallJustAboveTheThresholdFires() {
        assertTrue(tickFrom(REF, down(REF).subtract(CENT)).isPresent());
    }

    /**
     * The move is rounded HALF_UP to 6 decimals before the comparison, so a move a hair under the
     * threshold (here 0.0299995 of the reference) rounds up to it and fires. Pinned as it is.
     */
    @Test
    void moveRoundedUpToTheThresholdAtSixDecimalsFires() {
        BigDecimal ref = new BigDecimal("10000");
        BigDecimal hairBelow = up(ref).subtract(new BigDecimal("0.005"));
        assertTrue(tickFrom(ref, hairBelow).isPresent());
        assertTrue(tickFrom(ref, hairBelow.subtract(new BigDecimal("0.001"))).isEmpty());
    }

    /** A zero reference price is not guarded: the division throws. Pinned as it is. */
    @Test
    void zeroReferencePriceThrows() {
        TriggerEvaluator e = new TriggerEvaluator(SETTINGS);
        e.setReferencePrice("AAPL", BigDecimal.ZERO, T0);
        assertThrows(ArithmeticException.class, () -> e.onPriceTick("AAPL", new BigDecimal("1"), WITHIN));
    }

    /** The same holds when the zero comes from a first tick rather than from setReferencePrice. */
    @Test
    void zeroFirstTickBecomesReferenceAndNextTickThrows() {
        TriggerEvaluator e = new TriggerEvaluator(SETTINGS);
        assertTrue(e.onPriceTick("AAPL", BigDecimal.ZERO, T0).isEmpty());
        assertThrows(ArithmeticException.class, () -> e.onPriceTick("AAPL", new BigDecimal("1"), WITHIN));
    }
}
