package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A fill sets the T1 reference from another thread than the price stream. Both writers must share one
 * monitor, otherwise a tick's read-compare-write can overwrite the fill price. A lost update cannot be
 * caught reliably by a threaded test, so the lock is pinned by reflection and the behaviour sequentially.
 */
class TriggerEvaluatorReferenceRaceTest {

    private static final String S = "AAPL";
    private static final Instant T0 = Instant.parse("2026-10-23T15:00:00Z");

    private static TriggerEvaluator evaluator() {
        return new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), Duration.ofMinutes(15)));
    }

    @Test
    void setReferencePriceAndOnPriceTickShareTheInstanceMonitor() throws NoSuchMethodException {
        var set = TriggerEvaluator.class.getMethod("setReferencePrice", String.class, BigDecimal.class, Instant.class);
        var tick = TriggerEvaluator.class.getMethod("onPriceTick", String.class, BigDecimal.class, Instant.class);
        assertTrue(Modifier.isSynchronized(set.getModifiers()), "setReferencePrice must be synchronized");
        assertTrue(Modifier.isSynchronized(tick.getModifiers()), "onPriceTick must be synchronized");
        assertTrue(!Modifier.isStatic(set.getModifiers()) && !Modifier.isStatic(tick.getModifiers()),
                "both must lock the same instance monitor");
    }

    @Test
    void moveAfterAFillIsMeasuredFromTheFillPrice() {
        TriggerEvaluator e = evaluator();
        assertTrue(e.onPriceTick(S, new BigDecimal("100"), T0).isEmpty());

        e.setReferencePrice(S, new BigDecimal("150"), T0.plus(Duration.ofMinutes(1)));

        // 152 vs 150 is 1.33 %: below 3 %, no fire (against the old tick at 100 it would be 52 %).
        assertTrue(e.onPriceTick(S, new BigDecimal("152"), T0.plus(Duration.ofMinutes(2))).isEmpty());

        // 155 vs 150 is 3.33 %: fires.
        Optional<TriggerSignal> fired = e.onPriceTick(S, new BigDecimal("155"), T0.plus(Duration.ofMinutes(3)));
        assertTrue(fired.isPresent());
        assertEquals(TriggerType.PRICE_MOVE, fired.get().type());
        assertEquals(S, fired.get().symbol());
    }
}
