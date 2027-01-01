package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.PriceTick;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.MarketDataFeed;
import io.github.signalbot.domain.port.Notifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-018: the price stream follows the watchlist and comes back after a lost or dead connection. */
class PriceStreamReconnectTest {

    private static final class FakeFeed implements MarketDataFeed {
        final List<Set<String>> opened = new ArrayList<>();
        final List<Boolean> open = new ArrayList<>();
        Consumer<PriceTick> onTick;
        boolean down;

        @Override
        public AutoCloseable subscribe(Collection<String> symbols, Consumer<PriceTick> consumer) {
            if (down) {
                throw new IllegalStateException("no network");
            }
            int index = opened.size();
            opened.add(Set.copyOf(symbols));
            open.add(true);
            onTick = consumer;
            return new Subscription() {
                @Override
                public boolean isOpen() {
                    return open.get(index);
                }

                @Override
                public void close() {
                    open.set(index, false);
                }
            };
        }

        @Override
        public PriceSnapshot snapshot(String symbol) {
            throw new UnsupportedOperationException();
        }
    }

    private final FakeFeed feed = new FakeFeed();
    private final MarketClock market = mock(MarketClock.class);
    private final Notifier notifier = notifier();

    /** A channel that always gets the message out through {@code alert}. */
    private static Notifier notifier() {
        Notifier n = mock(Notifier.class);
        when(n.deliver(any(), any())).thenCallRealMethod();
        return n;
    }

    private final TriggerEvaluator evaluator = mock(TriggerEvaluator.class);
    private List<String> watched = List.of("AAPL");
    private Instant now = Instant.parse("2027-01-04T15:00:00Z");

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    private final PriceStreamRunner runner = new PriceStreamRunner(provider(feed), () -> watched, evaluator,
            mock(SignalDispatcher.class), new ExitGuard(), mock(ExitGuardHandler.class),
            mock(TrailingStateWriter.class), provider(market), provider(notifier), clock);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    private void marketOpen(boolean open) {
        when(market.isOpen(any(), any())).thenReturn(open);
    }

    @Test
    void aChangedWatchlistOpensOneNewStreamAndClosesTheOld() {
        runner.check();
        runner.check();
        watched = List.of("AAPL", "KO");

        runner.check();

        assertEquals(List.of(Set.of("AAPL"), Set.of("AAPL", "KO")), feed.opened);
        assertEquals(List.of(false, true), feed.open);
    }

    @Test
    void anEmptyWatchlistOpensNothingAndClosesWhatWasOpen() {
        watched = List.of();
        runner.check();
        assertTrue(feed.opened.isEmpty());
        watched = List.of("KO");
        runner.check();
        watched = List.of();

        runner.check();

        assertEquals(List.of(false), feed.open);
    }

    @Test
    void aLostConnectionIsOpenedAgain() {
        runner.check();
        feed.open.set(0, false);

        runner.check();

        assertEquals(2, feed.opened.size());
    }

    @Test
    void silenceMeansADeadConnectionOnlyWhileTheMarketIsOpen() {
        when(evaluator.onPriceTick(any(), any(), any())).thenReturn(Optional.empty());
        runner.check();
        now = now.plus(PriceStreamRunner.SILENCE).minusSeconds(1);
        feed.onTick.accept(new PriceTick("AAPL", BigDecimal.TEN, now));
        marketOpen(true);
        now = now.plus(Duration.ofMinutes(4));
        runner.check();
        assertEquals(1, feed.opened.size(), "a tick 4 minutes ago is not silence");

        now = now.plus(Duration.ofMinutes(1));
        marketOpen(false);
        runner.check();
        assertEquals(1, feed.opened.size(), "a closed market is silent by nature");

        marketOpen(true);
        runner.check();
        assertEquals(2, feed.opened.size());
        assertFalse(feed.open.get(0));
    }

    @Test
    void theOperatorIsToldOnceAfterFiveFailuresAndOnceWhenItWorksAgain() {
        feed.down = true;
        for (int i = 0; i < 8; i++) {
            runner.check();
        }
        verify(notifier, times(1)).alert(eq("Price stream"), contains("is down"));

        feed.down = false;
        runner.check();
        runner.check();

        verify(notifier, times(1)).alert("Price stream", "works again");
        assertEquals(1, feed.opened.size());
    }

    @Test
    void aStreamClosedRightAfterItOpensIsToldOnceAndRecoversWithTheFirstPrice() {
        when(evaluator.onPriceTick(any(), any(), any())).thenReturn(Optional.empty());
        marketOpen(true);
        for (int i = 0; i < 12; i++) {
            runner.check();
            feed.open.set(feed.open.size() - 1, false);
        }
        verify(notifier, times(1)).alert(eq("Price stream"), contains("is down"));

        runner.check();
        runner.check();
        verify(notifier, times(1)).alert(any(), any());   // open, but no price yet: not proven to work

        feed.onTick.accept(new PriceTick("AAPL", BigDecimal.TEN, now));
        runner.check();
        verify(notifier, times(1)).alert("Price stream", "works again");
    }

    @Test
    void aStreamThatStaysSilentInMarketHoursIsTold() {
        marketOpen(true);
        runner.check();
        for (int i = 0; i < PriceStreamRunner.FAILURES_BEFORE_ALERT; i++) {
            now = now.plus(PriceStreamRunner.SILENCE);
            runner.check();
        }
        verify(notifier, times(1)).alert(eq("Price stream"), contains("is down"));
    }

    /** One minute passes and the stream is checked. */
    private void minutes(int count) {
        for (int i = 0; i < count; i++) {
            now = now.plus(Duration.ofMinutes(1));
            runner.check();
        }
    }

    @Test
    void theCloseOfTheMarketDoesNotProveThatASilentStreamWorks() {
        when(evaluator.onPriceTick(any(), any(), any())).thenReturn(Optional.empty());
        marketOpen(true);
        runner.check();
        minutes(30);
        verify(notifier, times(1)).alert(eq("Price stream"), contains("is down"));

        marketOpen(false);
        minutes(10);
        feed.open.set(feed.open.size() - 1, false);   // the laptop sleeps at night
        minutes(10);
        verify(notifier, never()).alert("Price stream", "works again");

        feed.onTick.accept(new PriceTick("AAPL", BigDecimal.TEN, now));
        minutes(1);
        verify(notifier, times(1)).alert("Price stream", "works again");
    }

    @Test
    void silenceIsNoticedInRegularHoursWhenTheMarketClockFails() {
        when(market.isOpen(any(), any())).thenThrow(new IllegalStateException("clock down"));
        runner.check();

        minutes(30);

        verify(notifier, times(1)).alert(eq("Price stream"), contains("is down"));
    }

    @Test
    void anAlertThatDidNotGoOutIsSentAgain() {
        doReturn(false, false, true).when(notifier).deliver(any(), any());
        feed.down = true;

        for (int i = 0; i < 12; i++) {
            runner.check();
        }

        verify(notifier, times(3)).deliver(eq("Price stream"), contains("is down"));
    }
}
