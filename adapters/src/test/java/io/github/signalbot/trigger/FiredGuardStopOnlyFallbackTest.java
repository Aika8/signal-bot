package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.domain.model.Portfolio;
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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261218-20: {@link GuardLoader} arms a stored row whose trailing state is inconsistent (best/activated) as
 * stop-only. When that stop fires and deleting the row fails, the retry on the guard tick must still recognise the
 * row (it carries trailing levels the fired guard does not) and delete it, so a restart does not arm the fired stop
 * again. A new fill's trailing row (consistent state) with the same stop is still left alone.
 */
class FiredGuardStopOnlyFallbackTest {

    private static final TrailingLevels LEVELS = new TrailingLevels(bd("110"), bd("3"), bd("0.1"));

    private final RowStore store = new RowStore();
    private final PortfolioReader portfolioReader = mock(PortfolioReader.class);

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @SuppressWarnings("unchecked")
    private ExitGuardHandler handler(ExitGuard guard) {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(Notifier.class));
        when(portfolioReader.read()).thenReturn(new Portfolio(List.of(), bd("0"), Map.of(), Instant.now()));
        return new ExitGuardHandler(portfolioReader, provider, guard, store, mock(ExecutionService.class));
    }

    private ExitGuard load() {
        ExitGuard guard = new ExitGuard();
        new GuardLoader(guard, store, new TrailingStateWriter(guard, store)).run(null);
        return guard;
    }

    /** Loads the stored rows, fires AAPL's stop while deletes fail, and returns the handler. */
    private ExitGuardHandler fireLoadedStopWithDeleteFailing() {
        ExitGuard guard = load();
        ExitGuardHandler handler = handler(guard);
        store.failDeletes = true;
        ExitSignal fired = guard.onPrice("AAPL", bd("95")).orElseThrow();
        handler.handle(fired);
        assertTrue(store.rows.containsKey("AAPL"), "the failed delete left the row");
        store.failDeletes = false;
        return handler;
    }

    @Test
    void activatedWithoutBestRowIsDeletedOnRetry() {
        store.put(new StoredGuard("AAPL", bd("96"), null, LEVELS, null, true, null));

        fireLoadedStopWithDeleteFailing().onTick();

        assertFalse(store.rows.containsKey("AAPL"), "the fired stop's row is deleted once the store recovers");
        ExitGuard restarted = load();
        assertFalse(restarted.armedSymbols().contains("AAPL"), "a restart does not arm the fired stop again");
    }

    @Test
    void bestBeforeActivationRowIsDeletedOnRetry() {
        store.put(new StoredGuard("AAPL", bd("96"), null, LEVELS, bd("112"), false, null));

        fireLoadedStopWithDeleteFailing().onTick();

        assertFalse(store.rows.containsKey("AAPL"));
        assertFalse(load().armedSymbols().contains("AAPL"));
    }

    @Test
    void roundedStopOfAnInconsistentRowIsStillRecognised() {
        store.put(new StoredGuard("AAPL", bd("96.123457"), null, LEVELS, null, true, null));
        ExitGuard guard = new ExitGuard();
        ExitGuardHandler handler = handler(guard);
        // The in-memory stop is unrounded; the column holds it at scale 6.
        guard.arm("AAPL", bd("96.1234565"), null);
        store.failDeletes = true;
        handler.handle(guard.onPrice("AAPL", bd("95")).orElseThrow());
        store.failDeletes = false;

        handler.onTick();

        assertFalse(store.rows.containsKey("AAPL"));
    }

    @Test
    void newFillsConsistentTrailingRowWithTheSameStopIsNotDeleted() {
        store.put(new StoredGuard("AAPL", bd("96"), null, LEVELS, null, true, null));
        ExitGuardHandler handler = fireLoadedStopWithDeleteFailing();

        // A new BUY fill wrote its guard (same stop, trailing levels, not activated) before arming it in memory.
        store.put(new StoredGuard("AAPL", bd("96"), null, LEVELS, null, false, null));
        handler.onTick();
        handler.onTick();

        assertTrue(store.rows.containsKey("AAPL"), "the new fill's row stays");
        assertTrue(load().armedSymbols().contains("AAPL"));
    }

    @Test
    void inconsistentRowWithAnotherStopIsNotDeleted() {
        store.put(new StoredGuard("AAPL", bd("96"), null, LEVELS, null, true, null));
        ExitGuardHandler handler = fireLoadedStopWithDeleteFailing();

        store.put(new StoredGuard("AAPL", bd("80"), null, LEVELS, null, true, null));
        handler.onTick();

        assertTrue(store.rows.containsKey("AAPL"), "a row with another stop is not the fired guard's");
    }

    /** Stored guards in memory, written whole (any best/activated); {@code failDeletes} makes deletes throw. */
    private static final class RowStore extends PositionGuardStore {
        final Map<String, StoredGuard> rows = new LinkedHashMap<>();
        boolean failDeletes;

        RowStore() {
            super(null);
        }

        void put(StoredGuard row) {
            rows.put(row.secCode(), row);
        }

        @Override
        public void delete(String secCode) {
            if (failDeletes) {
                throw new IllegalStateException("db down");
            }
            rows.remove(secCode);
        }

        @Override
        public List<StoredGuard> findAllGuards() {
            return List.copyOf(rows.values());
        }
    }
}
