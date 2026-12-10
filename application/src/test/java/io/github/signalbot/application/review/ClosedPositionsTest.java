package io.github.signalbot.application.review;

import io.github.signalbot.application.review.ClosedPositions.Fill;
import io.github.signalbot.domain.model.Action;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClosedPositionsTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static Fill buy(String symbol, String qty) {
        return new Fill(symbol, Action.BUY, bd(qty), null);
    }

    private static Fill sell(String symbol, String qty, String r) {
        return new Fill(symbol, Action.SELL, bd(qty), r == null ? null : bd(r));
    }

    @Test
    void positionSoldInTwoHalvesIsOneTradeWithSummedR() {
        ClosedPositions c = ClosedPositions.of(List.of(
                buy("AAPL", "10"), sell("AAPL", "5", "1.0"), sell("AAPL", "5", "1.0")));
        assertEquals(List.of(bd("2.0000")), c.results());
        assertEquals(0, c.withoutR());
    }

    @Test
    void positionStillOpenGivesNoResult() {
        ClosedPositions c = ClosedPositions.of(List.of(buy("AAPL", "10"), sell("AAPL", "4", "0.5")));
        assertEquals(List.of(), c.results());
        assertEquals(0, c.withoutR());
    }

    @Test
    void oneSellWithoutRMakesThePositionWithoutR() {
        ClosedPositions c = ClosedPositions.of(List.of(
                buy("AAPL", "10"), sell("AAPL", "5", null), sell("AAPL", "5", "1.0")));
        assertEquals(List.of(), c.results());
        assertEquals(1, c.withoutR());
    }

    @Test
    void interleavedSymbolsAreKeptApart() {
        ClosedPositions c = ClosedPositions.of(List.of(
                buy("AAPL", "10"), buy("MSFT", "4"),
                sell("AAPL", "5", "0.5"), sell("MSFT", "2", "-0.5"),
                sell("MSFT", "2", "-0.25"), sell("AAPL", "5", "1.5")));
        assertEquals(List.of(bd("-0.7500"), bd("2.0000")), c.results());
        assertEquals(0, c.withoutR());
    }

    @Test
    void sellWithNothingHeldCountsAlone() {
        ClosedPositions c = ClosedPositions.of(List.of(
                sell("AAPL", "3", "0.4"), sell("MSFT", "2", null)));
        assertEquals(List.of(bd("0.4000")), c.results());
        assertEquals(1, c.withoutR());
    }

    @Test
    void wholePositionSellsGiveTodaysPerSellList() {
        ClosedPositions c = ClosedPositions.of(List.of(
                buy("AAPL", "10"), sell("AAPL", "10", "2.0000"),
                buy("MSFT", "3"), sell("MSFT", "3", "-1.0000"),
                buy("AAPL", "7"), sell("AAPL", "7", "0.0000"),
                buy("NVDA", "1"), sell("NVDA", "1", null)));
        assertEquals(List.of(bd("2.0000"), bd("-1.0000"), bd("0.0000")), c.results());
        assertEquals(1, c.withoutR());
    }

    @Test
    void addOnThenExitIsOnePosition() {
        ClosedPositions c = ClosedPositions.of(List.of(
                buy("AAPL", "5"), buy("AAPL", "5"), sell("AAPL", "10", "1.2"),
                buy("AAPL", "2"), sell("AAPL", "2", "-1")));
        assertEquals(List.of(bd("1.2000"), bd("-1.0000")), c.results());
    }

    @Test
    void sellBeyondHeldClosesAndNextBuyStartsFresh() {
        ClosedPositions c = ClosedPositions.of(List.of(
                buy("AAPL", "3"), sell("AAPL", "5", "1"), buy("AAPL", "4"), sell("AAPL", "2", "0.3")));
        assertEquals(List.of(bd("1.0000")), c.results());
        assertEquals(0, c.withoutR());
    }

    @Test
    void sumIsRoundedHalfUpToScaleFour() {
        ClosedPositions c = ClosedPositions.of(List.of(
                buy("AAPL", "2"), sell("AAPL", "1", "0.00005"), sell("AAPL", "1", "0")));
        assertEquals(List.of(bd("0.0001")), c.results());
    }

    @Test
    void noFillsNoResults() {
        ClosedPositions c = ClosedPositions.of(List.of());
        assertEquals(List.of(), c.results());
        assertEquals(0, c.withoutR());
    }

    @Test
    void nullInputIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> ClosedPositions.of(null));
        assertThrows(IllegalArgumentException.class,
                () -> ClosedPositions.of(List.of(new Fill("AAPL", Action.SELL, null, bd("1")))));
    }
}
