package io.github.signalbot.application.trigger;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T1 price-move window and reference reset: the window edge, the reset after a fire, per-symbol
 * references and the reason text. Threshold edges are covered by {@link TriggerEdgeTest}.
 */
class TriggerWindowTest {

    private static final Instant T0 = Instant.parse("2026-10-23T15:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(15);

    private static TriggerEvaluator evaluator(Duration window) {
        return new TriggerEvaluator(new TriggerSettings(new BigDecimal("0.03"), window));
    }

    private static BigDecimal p(String value) {
        return new BigDecimal(value);
    }

    @Test
    void tickExactlyAtTheEndOfTheWindowStillComparesWithTheReference() {
        TriggerEvaluator e = evaluator(WINDOW);
        e.onPriceTick("AAPL", p("100"), T0);

        Optional<TriggerSignal> signal = e.onPriceTick("AAPL", p("103"), T0.plus(WINDOW));

        assertTrue(signal.isPresent());
        assertEquals(TriggerType.PRICE_MOVE, signal.get().type());
        assertEquals(T0.plus(WINDOW), signal.get().at());
    }

    @Test
    void tickOneNanosecondAfterTheWindowResetsTheReference() {
        TriggerEvaluator e = evaluator(WINDOW);
        e.onPriceTick("AAPL", p("100"), T0);
        Instant justAfter = T0.plus(WINDOW).plusNanos(1);

        assertTrue(e.onPriceTick("AAPL", p("103"), justAfter).isEmpty());

        // 103 is now the reference: 105 is under 3% from it (but 5% from the old 100) ...
        assertTrue(e.onPriceTick("AAPL", p("105"), justAfter.plusSeconds(60)).isEmpty());
        // ... and exactly 3% above 103 fires.
        assertTrue(e.onPriceTick("AAPL", p("106.09"), justAfter.plusSeconds(120)).isPresent());
    }

    @Test
    void afterAFireTheNextTickIsMeasuredFromTheFiredPrice() {
        TriggerEvaluator e = evaluator(WINDOW);
        e.onPriceTick("AAPL", p("100"), T0);
        Instant fired = T0.plus(Duration.ofMinutes(5));
        assertTrue(e.onPriceTick("AAPL", p("103"), fired).isPresent());

        // 5% from 100, but under 3% from the fired 103: no second fire.
        assertTrue(e.onPriceTick("AAPL", p("105"), fired.plus(Duration.ofMinutes(1))).isEmpty());
        // Back at 100 is under 3% below 103: still nothing.
        assertTrue(e.onPriceTick("AAPL", p("100"), fired.plus(Duration.ofMinutes(2))).isEmpty());
        // 3% above 103, 14 minutes after the fire (19 after the first tick): the window runs from the fire.
        assertTrue(e.onPriceTick("AAPL", p("106.09"), fired.plus(Duration.ofMinutes(14))).isPresent());
    }

    @Test
    void twoSymbolsDoNotShareReferences() {
        TriggerEvaluator e = evaluator(WINDOW);
        e.onPriceTick("AAPL", p("100"), T0);

        // The first MSFT tick only sets the MSFT reference, even though AAPL has one.
        assertTrue(e.onPriceTick("MSFT", p("103"), T0.plusSeconds(30)).isEmpty());

        // AAPL is still measured from its own 100.
        assertTrue(e.onPriceTick("AAPL", p("103"), T0.plusSeconds(60)).isPresent());

        // A fire on AAPL (reference now 103) does not move the MSFT reference.
        Optional<TriggerSignal> msft = e.onPriceTick("MSFT", p("106.09"), T0.plusSeconds(90));
        assertTrue(msft.isPresent());
        assertEquals("MSFT", msft.get().symbol());

        // ... nor does the MSFT fire touch AAPL: 105 is under 3% from AAPL's 103.
        assertTrue(e.onPriceTick("AAPL", p("105"), T0.plusSeconds(120)).isEmpty());
    }

    @Test
    void reasonCarriesThePercentWithTwoDecimalsAndTheWindowInMinutes() {
        TriggerEvaluator e = evaluator(WINDOW);
        e.onPriceTick("AAPL", p("100"), T0);

        TriggerSignal signal = e.onPriceTick("AAPL", p("103.5"), T0.plusSeconds(60)).orElseThrow();

        assertEquals("price moved 3.50% within 15m", signal.reason());
    }

    @Test
    void reasonRoundsThePercentToTwoDecimalsForAFall() {
        TriggerEvaluator e = evaluator(WINDOW);
        e.onPriceTick("AAPL", p("300"), T0);

        // |290 - 300| / 300 = 3.3333...% -> 3.33
        TriggerSignal signal = e.onPriceTick("AAPL", p("290"), T0.plusSeconds(60)).orElseThrow();

        assertEquals("price moved 3.33% within 15m", signal.reason());
    }

    @Test
    void reasonShowsAWindowLongerThanAnHourInMinutes() {
        TriggerEvaluator e = evaluator(Duration.ofHours(2));
        e.onPriceTick("AAPL", p("100"), T0);

        TriggerSignal signal = e.onPriceTick("AAPL", p("104"), T0.plus(Duration.ofMinutes(90))).orElseThrow();

        assertEquals("price moved 4.00% within 120m", signal.reason());
    }
}
