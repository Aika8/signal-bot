package io.github.signalbot.fx;

import io.github.signalbot.config.FxSourceProperties;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.PositionStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** D-016: the first start with the bank's rate, when none was ever read. */
class NbkFirstRateTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 28);
    /** Monday 18:00 in Almaty. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-28T13:00:00Z"), ZoneOffset.UTC);

    private final NbkRatesClient client = mock(NbkRatesClient.class);
    private final PositionStore positions = mock(PositionStore.class);

    private static FxSnapshot rate(LocalDate date) {
        return new FxSnapshot(new BigDecimal("456.73"), new BigDecimal("488.52"), date, FxSnapshot.NBK);
    }

    private NbkFxRates rates(boolean held) {
        FxRateStore store = mock(FxRateStore.class);
        when(store.newest(any(), any())).thenReturn(Optional.empty());
        PositionStore.PaperPositionRow row = mock(PositionStore.PaperPositionRow.class);
        when(row.quantity()).thenReturn(BigDecimal.TEN);
        when(positions.findAll()).thenReturn(held ? List.of(row) : List.of());
        return new NbkFxRates(client, store,
                new FxSourceProperties(FxSourceProperties.Source.NBK, 5, "http://unused.test"), CLOCK, positions);
    }

    @Test
    void withHeldPositionsAndNoRateTheServiceDoesNotStart() {
        when(client.fetch()).thenThrow(new SourceFailureException("nbk", "HTTP 503"));
        assertThrows(IllegalStateException.class, rates(true)::loadSaved);
    }

    @Test
    void aRateNotInForceYetIsNoRateForThem() {
        when(client.fetch()).thenReturn(rate(MONDAY.plusDays(1)));
        assertThrows(IllegalStateException.class, rates(true)::loadSaved);
    }

    @Test
    void withHeldPositionsTheRateIsReadBeforeAnythingElse() {
        when(client.fetch()).thenReturn(rate(MONDAY));
        NbkFxRates rates = rates(true);
        rates.loadSaved();
        assertEquals(rate(MONDAY), rates.current());
    }

    @Test
    void withoutPositionsTheStartDoesNotWaitForTheBank() {
        assertDoesNotThrow(rates(false)::loadSaved);
        verifyNoInteractions(client);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anIgnoredRateIsNotAGoodReadAndTheBankIsAskedUntilThereIsOne() {
        when(client.fetch()).thenReturn(rate(MONDAY.plusDays(1)), rate(MONDAY.plusDays(1)), rate(MONDAY));
        NbkFxRates rates = rates(false);
        rates.loadSaved();
        NbkFxRateJob job = new NbkFxRateJob(rates, mock(ObjectProvider.class), CLOCK);

        job.scheduledRead();
        job.scheduledRead();
        verify(client, times(2)).fetch();
        job.readWhileMissing();
        assertEquals(rate(MONDAY), rates.current());
        job.readWhileMissing();
        verify(client, times(3)).fetch();
    }
}
