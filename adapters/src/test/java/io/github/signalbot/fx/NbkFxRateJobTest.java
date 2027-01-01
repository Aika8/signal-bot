package io.github.signalbot.fx;

import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** When the bank is asked, and how often the operator is told about a rate that cannot be used. */
class NbkFxRateJobTest {

    private static final RuntimeException DOWN = new SourceFailureException("nbk", "HTTP 503");

    private final NbkFxRates rates = mock(NbkFxRates.class);
    private final Notifier notifier = mock(Notifier.class);
    private final Clock clock = mock(Clock.class);
    private NbkFxRateJob job;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(clock.withZone(any())).thenAnswer(i -> Clock.fixed(clock.instant(), i.getArgument(0, ZoneId.class)));
        when(rates.staleReason()).thenReturn(Optional.empty());
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        job = new NbkFxRateJob(rates, notifiers, clock);
    }

    private void readAt(String almaty) {
        when(clock.instant()).thenReturn(LocalDateTime.parse(almaty).toInstant(ZoneOffset.ofHours(5)));
        job.scheduledRead();
    }

    @Test
    void theConfiguredAttemptsAreFourInTheMorningAndFourFromSix() throws IOException {
        Object cron = new YamlPropertySourceLoader().load("yml", new ClassPathResource("application.yml")).get(0)
                .getProperty("signalbot.fx.nbk-cron");
        CronExpression expression = CronExpression.parse(cron.toString());
        List<String> times = new ArrayList<>();
        LocalDateTime next = LocalDateTime.parse("2026-12-28T00:00");
        for (int i = 0; i < 8; i++) {
            next = expression.next(next);
            times.add(next.toString());
        }
        assertEquals(List.of("2026-12-28T09:00", "2026-12-28T09:30", "2026-12-28T10:00", "2026-12-28T10:30",
                "2026-12-28T18:00", "2026-12-28T18:30", "2026-12-28T19:00", "2026-12-28T19:30"), times);
    }

    @Test
    void afterAGoodReadTheRestOfTheHalfDayIsSkipped() {
        readAt("2026-12-28T09:00");
        readAt("2026-12-28T09:30");
        verify(rates, times(1)).refresh();

        readAt("2026-12-28T18:00");
        readAt("2026-12-28T18:30");
        verify(rates, times(2)).refresh();

        readAt("2026-12-29T09:00");
        verify(rates, times(3)).refresh();
    }

    @Test
    void aFailedReadIsTriedAgainAtTheNextAttempt() {
        doThrow(DOWN).doThrow(DOWN).doNothing().when(rates).refresh();

        readAt("2026-12-28T18:00");
        readAt("2026-12-28T18:30");
        readAt("2026-12-28T19:00");
        readAt("2026-12-28T19:30");

        verify(rates, times(3)).refresh();
        verify(notifier, never()).alert(any(), any());
    }

    @Test
    void aFailedReadAtStartupDoesNotStopTheStartup() {
        doThrow(DOWN).when(rates).refresh();

        assertDoesNotThrow(() -> job.run(null));
    }

    @Test
    void aGoodStartupReadDoesNotReplaceTheEveningOne() {
        when(clock.instant()).thenReturn(Instant.parse("2026-12-28T09:00:00Z"));
        job.run(null);

        readAt("2026-12-28T18:00");

        verify(rates, times(2)).refresh();
    }

    @Test
    void aStaleRateIsToldOnceAndAgainOnlyAfterItRecovered() {
        when(rates.staleReason()).thenReturn(Optional.of("FX rate is stale: for 2026-12-22"));
        job.midnightCheck();
        doThrow(DOWN).when(rates).refresh();
        readAt("2026-12-28T09:00");
        readAt("2026-12-28T09:30");
        job.midnightCheck();
        verify(notifier, times(1)).alert(eq("FX"), contains("stale"));

        when(rates.staleReason()).thenReturn(Optional.empty());
        doNothing().when(rates).refresh();
        readAt("2026-12-28T10:00");
        when(rates.staleReason()).thenReturn(Optional.of("FX rate is stale: for 2026-12-28"));
        job.midnightCheck();
        verify(notifier, times(2)).alert(eq("FX"), contains("stale"));
    }

    @Test
    void aRateNeverReadIsToldOnce() {
        doThrow(DOWN).when(rates).refresh();
        when(rates.staleReason()).thenThrow(new SourceFailureException("fx", "no FX rate read yet"));

        job.run(null);
        job.midnightCheck();

        verify(notifier, times(1)).alert(eq("FX"), contains("no FX rate read yet"));
    }
}
