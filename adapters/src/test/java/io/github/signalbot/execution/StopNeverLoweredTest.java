package io.github.signalbot.execution;

import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** AUTO-20261203-2: the one copy of "the stop is never moved down", shared by the fill and the BUY prompt. */
class StopNeverLoweredTest {

    private static StoredGuard guard(String symbol, String stop) {
        return new StoredGuard(symbol, stop == null ? null : new BigDecimal(stop), null, null, null, false, null);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    void noStoredGuardArmsTheNewStop() {
        assertEquals(Optional.empty(), StopNeverLowered.keptStop("AAPL", bd("182.40"), List.of()));
        assertEquals(bd("182.40"), StopNeverLowered.stopToArm("AAPL", bd("182.40"), List.of()));
    }

    @Test
    void higherStoredStopOfTheSameSymbolIsKept() {
        List<StoredGuard> guards = List.of(guard("MSFT", "400.00"), guard("AAPL", "185.00"));

        assertEquals(Optional.of(bd("185.00")), StopNeverLowered.keptStop("AAPL", bd("182.40"), guards));
        assertEquals(bd("185.00"), StopNeverLowered.stopToArm("AAPL", bd("182.40"), guards));
    }

    @Test
    void lowerOrEqualStoredStopGivesWayToTheNewStop() {
        assertEquals(Optional.empty(),
                StopNeverLowered.keptStop("AAPL", bd("182.40"), List.of(guard("AAPL", "180.00"))));
        assertEquals(Optional.empty(),
                StopNeverLowered.keptStop("AAPL", bd("182.40"), List.of(guard("AAPL", "182.4"))));
    }

    @Test
    void missingNewStopKeepsAnyStoredStop() {
        assertEquals(Optional.of(bd("120.00")),
                StopNeverLowered.keptStop("AAPL", null, List.of(guard("AAPL", "120.00"))));
    }

    @Test
    void storedGuardWithoutStopOrOfAnotherSymbolIsIgnored() {
        List<StoredGuard> guards = List.of(guard("AAPL", null), guard("MSFT", "999.00"));

        assertEquals(Optional.empty(), StopNeverLowered.keptStop("AAPL", bd("182.40"), guards));
        assertNull(StopNeverLowered.stopToArm("AAPL", null, guards));
    }
}
