package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.TrailingLevels;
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
import org.springframework.scheduling.annotation.Scheduled;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261128-1: when deleting the stored guard of a fired exit fails, the delete is retried on the guard tick, so
 * once the store recovers the row is gone and a later restart ({@link GuardLoader} with a fresh guard and handler)
 * does not re-arm the fired guard. A newer row written for the symbol is never deleted by the retry.
 */
class FiredGuardRestartTest {

    private final FlakyGuardStore guardStore = new FlakyGuardStore();
    private final PortfolioReader portfolioReader = mock(PortfolioReader.class);
    private final ExitGuard exitGuard = new ExitGuard();
    private final ExitGuardHandler handler = handler(exitGuard);

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @SuppressWarnings("unchecked")
    private ExitGuardHandler handler(ExitGuard guard) {
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(mock(Notifier.class));
        return new ExitGuardHandler(portfolioReader, provider, guard, guardStore, mock(ExecutionService.class));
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

    /** A real restart: a new guard and nothing remembered in memory, then the loader reads the store. */
    private ExitGuard restart() {
        ExitGuard restarted = new ExitGuard();
        new GuardLoader(restarted, guardStore, new TrailingStateWriter(restarted, guardStore)).run(null);
        return restarted;
    }

    @Test
    void theNextTickDeletesTheFiredRowSoARestartDoesNotReArmIt() {
        holdsNothing();
        armStored("AAPL", "96");
        armStored("MSFT", "90");
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        handler.onTick();

        assertFalse(guardStore.rows.containsKey("AAPL"), "the stored row is gone without another exit");
        ExitGuard restarted = restart();
        assertFalse(restarted.armedSymbols().contains("AAPL"), "the fired symbol is not armed again");
        assertTrue(restarted.onPrice("AAPL", bd("95")).isEmpty());
        assertTrue(restarted.armedSymbols().contains("MSFT"), "other guards are re-armed as before");
        assertTrue(guardStore.rows.containsKey("MSFT"));
    }

    @Test
    void ticksKeepRetryingWhileTheStoreFails() {
        holdsNothing();
        armStored("AAPL", "96");
        fireWithStoreDown("AAPL", "95");

        handler.onTick();
        guardStore.down = false;
        guardStore.failDeletesOnly = true;
        assertEquals(Set.of("AAPL"), handler.retryFailedDeletes());
        assertTrue(guardStore.rows.containsKey("AAPL"));

        guardStore.failDeletesOnly = false;
        handler.onTick();
        assertFalse(guardStore.rows.containsKey("AAPL"), "deleted once the store accepts it");
        assertEquals(Set.of(), handler.retryFailedDeletes());
    }

    @Test
    void theRetryRunsOnTheGuardSchedule() throws NoSuchMethodException {
        Scheduled scheduled = ExitGuardHandler.class.getMethod("onTick").getAnnotation(Scheduled.class);
        assertEquals("${signalbot.trigger.guard-snapshot-ms:30000}", scheduled.fixedDelayString());
    }

    @Test
    void aSymbolArmedAgainByANewVerdictKeepsItsNewStoredGuard() {
        holdsNothing();
        armStored("AAPL", "96");
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        armStored("AAPL", "80");
        handler.onTick();

        assertEquals(0, bd("80").compareTo(guardStore.rows.get("AAPL").stop()));
        assertTrue(restart().armedSymbols().contains("AAPL"), "the new guard is re-armed");
    }

    @Test
    void aNewFillsRowWrittenBeforeItsInMemoryArmIsNotDeleted() {
        holdsNothing();
        armStored("AAPL", "96");
        fireWithStoreDown("AAPL", "95");

        // A new BUY fill wrote its guard (stop never lowered, so the same stop, plus trailing levels) and has not
        // armed it in memory yet when the tick runs.
        guardStore.down = false;
        guardStore.upsert("AAPL", bd("96"), null);
        guardStore.saveTrailing("AAPL", new TrailingLevels(bd("110"), bd("3"), bd("0.1")), null);
        handler.onTick();
        handler.onTick();

        assertTrue(guardStore.rows.containsKey("AAPL"), "the new fill's row stays");
        assertTrue(restart().armedSymbols().contains("AAPL"));
    }

    @Test
    void aFiredTrailingGuardIsRecognisedByItsLevels() {
        holdsNothing();
        TrailingLevels levels = new TrailingLevels(bd("110"), bd("3"), bd("0.1"));
        guardStore.upsert("AAPL", bd("96"), null);
        guardStore.saveTrailing("AAPL", levels, null);
        exitGuard.armTrailing("AAPL", bd("96"), levels);
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        handler.onTick();

        assertFalse(guardStore.rows.containsKey("AAPL"));
        assertFalse(restart().armedSymbols().contains("AAPL"));
    }

    @Test
    void aFiredTrailingGuardIsRecognisedWhenTheStoreRoundsItsLevels() {
        holdsNothing();
        guardStore.roundLikePostgres = true;
        // spread = 0.1 × ATR with ATR at scale 6: 7 decimals in memory, 6 in the NUMERIC(20, 6) column.
        TrailingLevels levels = new TrailingLevels(bd("110.4321235"), bd("3.7037013"), bd("0.1234567"));
        guardStore.upsert("AAPL", bd("96.1234565"), null);
        guardStore.saveTrailing("AAPL", levels, null);
        exitGuard.armTrailing("AAPL", bd("96.1234565"), levels);
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        handler.onTick();

        assertFalse(guardStore.rows.containsKey("AAPL"), "the fired guard's rounded row is deleted");
        assertFalse(restart().armedSymbols().contains("AAPL"));
    }

    @Test
    void aFiredFixedStopIsRecognisedWhenTheStoreRoundsIt() {
        holdsNothing();
        guardStore.roundLikePostgres = true;
        guardStore.upsert("AAPL", bd("96.1234565"), null);
        exitGuard.arm("AAPL", bd("96.1234565"), null);
        fireWithStoreDown("AAPL", "95");

        guardStore.down = false;
        handler.onTick();

        assertFalse(guardStore.rows.containsKey("AAPL"), "the fired stop's rounded row is deleted");
        assertFalse(restart().armedSymbols().contains("AAPL"));
    }

    @Test
    void aRoundedRowWithOtherLevelsIsStillNotDeleted() {
        holdsNothing();
        guardStore.roundLikePostgres = true;
        TrailingLevels levels = new TrailingLevels(bd("110.4321235"), bd("3.7037013"), bd("0.1234567"));
        guardStore.upsert("AAPL", bd("96"), null);
        guardStore.saveTrailing("AAPL", levels, null);
        exitGuard.armTrailing("AAPL", bd("96"), levels);
        fireWithStoreDown("AAPL", "95");

        // A new fill's row whose spread differs in the 6th decimal.
        guardStore.down = false;
        guardStore.saveTrailing("AAPL", new TrailingLevels(bd("110.4321235"), bd("3.7037013"), bd("0.123458")),
                null);
        handler.onTick();

        assertTrue(guardStore.rows.containsKey("AAPL"), "a row with other levels stays");
    }

    /**
     * Stored guards in memory; {@code down} fails every call, {@code failDeletesOnly} fails deletes only,
     * {@code roundLikePostgres} stores levels at scale 6 half-up like the {@code NUMERIC(20, 6)} columns.
     */
    private static final class FlakyGuardStore extends PositionGuardStore {
        final Map<String, StoredGuard> rows = new LinkedHashMap<>();
        boolean down;
        boolean failDeletesOnly;
        boolean roundLikePostgres;

        FlakyGuardStore() {
            super(null);
        }

        private void check() {
            if (down) {
                throw new IllegalStateException("db down");
            }
        }

        private BigDecimal col(BigDecimal v) {
            return v == null || !roundLikePostgres ? v : v.setScale(6, java.math.RoundingMode.HALF_UP);
        }

        @Override
        public void upsert(String secCode, BigDecimal stop, BigDecimal takeProfit) {
            check();
            rows.put(secCode, new StoredGuard(secCode, col(stop), col(takeProfit), null, null, false, null));
        }

        @Override
        public void saveTrailing(String secCode, TrailingLevels trailing, BigDecimal riskKzt) {
            check();
            StoredGuard r = rows.get(secCode);
            TrailingLevels stored = trailing == null ? null
                    : new TrailingLevels(col(trailing.activation()), col(trailing.offset()), col(trailing.spread()));
            rows.put(secCode, new StoredGuard(secCode, r.stop(), r.takeProfit(), stored, null, false, riskKzt));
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
