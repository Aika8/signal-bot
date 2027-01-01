package io.github.signalbot.fx;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.FxSourceProperties;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which rate is in use, and when it is too old to size a BUY with. Almaty is UTC+5. */
class NbkFxRatesTest {

    /** Monday 28 December 2026, 18:00 in Almaty. */
    private static final Instant MONDAY_EVENING = Instant.parse("2026-12-28T13:00:00Z");
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 28);

    private final NbkRatesClient client = mock(NbkRatesClient.class);
    private final FxRateStore store = mock(FxRateStore.class);

    private static FxSnapshot rate(LocalDate date, String usd) {
        return new FxSnapshot(new BigDecimal(usd), new BigDecimal("488.52"), date, FxSnapshot.NBK);
    }

    private NbkFxRates rates(Instant now, FxSnapshot saved) {
        when(store.newest(any(), any())).thenReturn(Optional.ofNullable(saved));
        NbkFxRates rates = new NbkFxRates(client, store,
                new FxSourceProperties(FxSourceProperties.Source.NBK, 5, "http://unused.test"),
                Clock.fixed(now, ZoneOffset.UTC));
        rates.loadSaved();
        return rates;
    }

    @Test
    void aGoodReadIsUsedAndSaved() {
        NbkFxRates rates = rates(MONDAY_EVENING, null);
        when(client.fetch()).thenReturn(rate(MONDAY, "456.73"));

        rates.refresh();

        assertEquals(rate(MONDAY, "456.73"), rates.current());
        verify(store).save(rate(MONDAY, "456.73"), MONDAY_EVENING);
    }

    @Test
    void tomorrowsRateIsIgnoredTodayAndTakenInTheMorning() {
        FxSnapshot tuesday = rate(MONDAY.plusDays(1), "470");
        when(client.fetch()).thenReturn(tuesday);

        NbkFxRates evening = rates(MONDAY_EVENING, rate(MONDAY, "456.73"));
        evening.refresh();
        assertEquals(MONDAY, evening.current().date());
        verify(store, never()).save(any(), any());

        // 19:30Z is already Tuesday 00:30 in Almaty though still Monday in UTC.
        NbkFxRates afterMidnight = rates(Instant.parse("2026-12-28T19:30:00Z"), rate(MONDAY, "456.73"));
        afterMidnight.refresh();
        assertEquals(tuesday, afterMidnight.current());
    }

    @Test
    void onlyAFutureRateMeansNoRate() {
        NbkFxRates rates = rates(MONDAY_EVENING, null);
        when(client.fetch()).thenReturn(rate(MONDAY.plusDays(1), "470"));

        rates.refresh();

        assertThrows(SourceFailureException.class, rates::current);
    }

    @Test
    void overAWeekendFridaysRateStaysFresh() {
        LocalDate friday = LocalDate.of(2026, 12, 25);
        NbkFxRates sunday = rates(Instant.parse("2026-12-27T13:00:00Z"), rate(friday, "455"));
        when(client.fetch()).thenReturn(rate(friday, "455"));

        sunday.refresh();

        assertEquals(friday, sunday.current().date());
        assertTrue(sunday.staleReason().isEmpty());
    }

    @Test
    void fiveDaysOldIsFreshSixIsStale() {
        assertTrue(rates(MONDAY_EVENING, rate(MONDAY.minusDays(5), "450")).staleReason().isEmpty());

        String reason = rates(MONDAY_EVENING, rate(MONDAY.minusDays(6), "450")).staleReason().orElseThrow();
        assertEquals("FX rate is stale: the last NBK rate is for 2026-12-22, more than 5 days ago", reason);
    }

    @Test
    void theAgeIsCountedInAlmatyDays() {
        // 18:59Z = 23:59 Monday, 19:00Z = 00:00 Tuesday in Almaty.
        FxSnapshot wednesday = rate(LocalDate.of(2026, 12, 23), "450");
        assertTrue(rates(Instant.parse("2026-12-28T18:59:00Z"), wednesday).staleReason().isEmpty());
        assertTrue(rates(Instant.parse("2026-12-28T19:00:00Z"), wednesday).staleReason().isPresent());
    }

    @Test
    void aFailedReadKeepsTheLastGoodRate() {
        NbkFxRates rates = rates(MONDAY_EVENING, rate(MONDAY.minusDays(3), "455"));
        when(client.fetch()).thenThrow(new SourceFailureException("nbk", "malformed XML"));

        assertThrows(SourceFailureException.class, rates::refresh);

        assertEquals(rate(MONDAY.minusDays(3), "455"), rates.current());
    }

    @Test
    void anOlderRateThanTheOneInUseIsIgnored() {
        NbkFxRates rates = rates(MONDAY_EVENING, rate(MONDAY, "456.73"));
        when(client.fetch()).thenReturn(rate(MONDAY.minusDays(1), "455"));

        rates.refresh();

        assertEquals(MONDAY, rates.current().date());
        verify(store, never()).save(any(), any());
    }

    @Test
    void aRateThatCannotBeSavedIsStillUsed() {
        NbkFxRates rates = rates(MONDAY_EVENING, null);
        when(client.fetch()).thenReturn(rate(MONDAY, "456.73"));
        doThrow(new DataAccessResourceFailureException("db down")).when(store).save(any(), any());

        rates.refresh();

        assertEquals(MONDAY, rates.current().date());
    }

    @Test
    void withoutAnyRateConvertingThrowsAndTheConstantsAreNotUsed() {
        NbkFxRates rates = rates(MONDAY_EVENING, null);
        FxConverter fx = converter(rates);

        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> fx.toKzt(BigDecimal.TEN, Ccy.USD));
        assertTrue(e.getMessage().contains("no FX rate read yet"));
        assertThrows(SourceFailureException.class, () -> fx.rateOf(Ccy.EUR));
        assertEquals(BigDecimal.TEN, fx.toKzt(BigDecimal.TEN, Ccy.KZT), "tenge needs no rate");
    }

    @Test
    void anOldRateStillConverts() {
        FxConverter fx = converter(rates(MONDAY_EVENING, rate(MONDAY.minusDays(30), "450")));

        assertEquals(0, new BigDecimal("4500").compareTo(fx.toKzt(BigDecimal.TEN, Ccy.USD)));
        assertTrue(fx.staleReason().isPresent());
    }

    @Test
    void fixedRatesAreNeverStaleAndHaveNoDate() {
        FxConverter fixed = new FxConverter(new FxProperties(new BigDecimal("525"), new BigDecimal("565")));

        assertTrue(fixed.staleReason().isEmpty());
        assertTrue(fixed.datedSnapshot().isEmpty());
        assertEquals("FIXED", fixed.snapshot().source());
    }

    @SuppressWarnings("unchecked")
    private static FxConverter converter(FxRateSource source) {
        ObjectProvider<FxRateSource> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(source);
        return new FxConverter(new FxProperties(new BigDecimal("525"), new BigDecimal("565")),
                new FxSourceProperties(FxSourceProperties.Source.NBK, 5, "http://unused.test"), provider);
    }
}
