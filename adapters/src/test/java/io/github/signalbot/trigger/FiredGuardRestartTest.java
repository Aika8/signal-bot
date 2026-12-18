package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261128-1: when deleting the stored guard of a fired exit fails, the row must not re-arm the fired guard
 * once {@link GuardLoader} runs: the delete is retried first, and the guard is skipped while it still fails.
 */
class FiredGuardRestartTest {

    private final FlakyGuardStore guardStore = new FlakyGuardStore();
    private final PortfolioReader portfolioReader = mock(PortfolioReader.class);
    private final ExitGuard exitGuard = new ExitGuard();
    private final ExitGuardHandler handler = handler();

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @SuppressWarnings("unchecked")
    private ExitGuardHandler handler() {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(Notifier.class));
        return new ExitGuardHandler(portfolioReader, provider, exitGuard, guardStore, mock(ExecutionService.class));
    }

    private void holdsNothing() {
        Position other = new Position("MSFT", null, Venue.US, bd("1"), bd("1"), bd("100"), bd("110"),
                Ccy.USD, bd("0"), bd("0"), bd("0"), false, false, Instant.now());
        when(portfolioReader.read()).thenReturn(new Portfolio(List.of(other), bd("0"), Map.of(), Instant.now()));
    }

    private void armStored(String symbol, String stop) {
        guardStore.upsert(symbol, bd(stop), null);
        exitGuard.arm(symbol, bd(stop), null);
    }

    private void fireWithStoreDown(String symbol, String price) {
        guardStore.down = true;
        ExitSignal fired = exitGuard.onPrice(symbol, bd(price)).orElseThrow();
        handler.handle(fired);
        assertTrue(guardStore.rows.containsKey(symbol), "the failed delete left the row");
    }

    private ExitGuard restart() {
        ExitGuard restarted = new ExitGuard();
        new GuardLoader(restarted, guardStore, new TrailingStateWriter(restarted, guardStore), handler).run(null);
        return restarted;
    }

    @Test
    void aFiredGuardWhoseDeleteFailedIsDeletedAndNotReArmedOnceTheStoreRecovers() {
        holdsNothing();
        armStored("AAPL", "96");
        armStored("MSFT", "90");
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        ExitGuard restarted = restart();

        assertFalse(restarted.armedSymbols().contains("AAPL"), "the fired symbol is not armed again");
        assertTrue(restarted.onPrice("AAPL", bd("95")).isEmpty());
        assertFalse(guardStore.rows.containsKey("AAPL"), "the stored row is gone");
        assertTrue(restarted.armedSymbols().contains("MSFT"), "other guards are re-armed as before");
    }

    @Test
    void whileTheDeleteStillFailsTheFiredGuardIsNotReArmed() {
        holdsNothing();
        armStored("AAPL", "96");
        fireWithStoreDown("AAPL", "95");

        guardStore.failDeletesOnly = true;
        guardStore.down = false;
        ExitGuard restarted = restart();

        assertFalse(restarted.armedSymbols().contains("AAPL"));
        assertTrue(guardStore.rows.containsKey("AAPL"));

        guardStore.failDeletesOnly = false;
        ExitGuard again = restart();
        assertFalse(again.armedSymbols().contains("AAPL"));
        assertFalse(guardStore.rows.containsKey("AAPL"), "deleted once the store accepts it");
    }

    @Test
    void theNextExitRetriesAnEarlierFailedDelete() {
        holdsNothing();
        armStored("AAPL", "96");
        armStored("MSFT", "90");
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        handler.handle(exitGuard.onPrice("MSFT", bd("89")).orElseThrow());

        assertFalse(guardStore.rows.containsKey("AAPL"));
        assertFalse(guardStore.rows.containsKey("MSFT"));
    }

    @Test
    void aSymbolArmedAgainByANewVerdictKeepsItsNewStoredGuard() {
        holdsNothing();
        armStored("AAPL", "96");
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        armStored("AAPL", "80");
        ExitGuard restarted = restart();

        assertTrue(restarted.armedSymbols().contains("AAPL"), "the new guard is re-armed");
        assertEquals(0, bd("80").compareTo(guardStore.rows.get("AAPL").stop()));
    }

    /** Stored guards in memory; {@code down} fails every call, {@code failDeletesOnly} fails deletes only. */
    private static final class FlakyGuardStore extends PositionGuardStore {
        final Map<String, StoredGuard> rows = new LinkedHashMap<>();
        boolean down;
        boolean failDeletesOnly;

        FlakyGuardStore() {
            super(null);
        }

        private void check() {
            if (down) {
                throw new IllegalStateException("db down");
            }
        }

        @Override
        public void upsert(String secCode, BigDecimal stop, BigDecimal takeProfit) {
            check();
            rows.put(secCode, new StoredGuard(secCode, stop, takeProfit, null, null, false, null));
        }

        @Override
        public void delete(String secCode) {
            check();
            if (failDeletesOnly) {
                throw new IllegalStateException("delete refused");
            }
            rows.remove(secCode);
        }

        @Override
        public List<StoredGuard> findAllGuards() {
            check();
            return List.copyOf(rows.values());
        }
    }
}
