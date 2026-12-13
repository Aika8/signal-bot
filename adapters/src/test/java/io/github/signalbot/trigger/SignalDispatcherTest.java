package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.Debouncer;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.TriggerProperties;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * {@link SignalDispatcher}: per-symbol debounce, then dry-run log or the live handler.
 * The debounce key is the symbol only (DECISIONS.md, "Questions of 2026-11-26"): a different trigger type on
 * the same symbol inside the window is debounced too.
 */
class SignalDispatcherTest {

    private static final Instant T0 = Instant.parse("2026-12-11T15:00:00Z");
    /** application.yml: debounce-minutes: 10. */
    private static final int DEBOUNCE_MINUTES = 10;

    private final LiveDecisionHandler liveHandler = mock(LiveDecisionHandler.class);

    private static TriggerProperties props(boolean dryRun) {
        return new TriggerProperties(dryRun, new BigDecimal("0.03"), 15, DEBOUNCE_MINUTES, 2,
                "0 */5 * * * *", "0 0 6 * * *");
    }

    private SignalDispatcher dispatcher(boolean dryRun) {
        return new SignalDispatcher(new Debouncer(Duration.ofMinutes(DEBOUNCE_MINUTES)), props(dryRun), liveHandler);
    }

    private static TriggerSignal signal(String symbol, TriggerType type, Instant at) {
        return new TriggerSignal(symbol, type, type + " on " + symbol, at);
    }

    @Test
    void newsRightAfterPriceMoveOnTheSameSymbolIsDebounced() {
        SignalDispatcher dispatcher = dispatcher(false);
        TriggerSignal priceMove = signal("AAPL", TriggerType.PRICE_MOVE, T0);
        TriggerSignal news = signal("AAPL", TriggerType.NEWS, T0.plusSeconds(60));

        dispatcher.dispatch(priceMove);
        dispatcher.dispatch(news);

        verify(liveHandler).handle(priceMove);
        verify(liveHandler, never()).handle(news);
        verifyNoMoreInteractions(liveHandler);
    }

    @Test
    void sameSymbolOneNanosecondBeforeTheWindowEndsIsDebounced() {
        SignalDispatcher dispatcher = dispatcher(false);
        TriggerSignal first = signal("AAPL", TriggerType.PRICE_MOVE, T0);
        TriggerSignal late = signal("AAPL", TriggerType.EARNINGS,
                T0.plus(Duration.ofMinutes(DEBOUNCE_MINUTES)).minusNanos(1));

        dispatcher.dispatch(first);
        dispatcher.dispatch(late);

        verify(liveHandler).handle(first);
        verify(liveHandler, never()).handle(late);
    }

    @Test
    void sameSymbolAfterTheWindowGoesThroughAgain() {
        SignalDispatcher dispatcher = dispatcher(false);
        TriggerSignal first = signal("AAPL", TriggerType.PRICE_MOVE, T0);
        TriggerSignal next = signal("AAPL", TriggerType.NEWS, T0.plus(Duration.ofMinutes(DEBOUNCE_MINUTES)));

        dispatcher.dispatch(first);
        dispatcher.dispatch(next);

        verify(liveHandler).handle(first);
        verify(liveHandler).handle(next);
    }

    @Test
    void anotherSymbolIsNotDebounced() {
        SignalDispatcher dispatcher = dispatcher(false);
        TriggerSignal aapl = signal("AAPL", TriggerType.PRICE_MOVE, T0);
        TriggerSignal msft = signal("MSFT", TriggerType.NEWS, T0.plusSeconds(60));

        dispatcher.dispatch(aapl);
        dispatcher.dispatch(msft);

        verify(liveHandler).handle(aapl);
        verify(liveHandler).handle(msft);
        verifyNoMoreInteractions(liveHandler);
    }

    @Test
    void dryRunNeverCallsTheLiveHandler() {
        SignalDispatcher dispatcher = dispatcher(true);

        dispatcher.dispatch(signal("AAPL", TriggerType.PRICE_MOVE, T0));
        dispatcher.dispatch(signal("MSFT", TriggerType.NEWS, T0));
        dispatcher.dispatch(signal("NVDA", TriggerType.EARNINGS, T0.plus(Duration.ofHours(1))));
        dispatcher.dispatch(signal("AAPL", TriggerType.NEWS, T0.plus(Duration.ofHours(1))));

        verify(liveHandler, never()).handle(any());
    }

    @Test
    void dryRunStillConsumesTheDebounceWindow() {
        // One Debouncer shared by a dry-run and a live dispatcher: the dry-run pass records the dispatch,
        // so a live trigger on the same symbol inside the window is debounced.
        Debouncer shared = new Debouncer(Duration.ofMinutes(DEBOUNCE_MINUTES));
        SignalDispatcher dry = new SignalDispatcher(shared, props(true), liveHandler);
        SignalDispatcher live = new SignalDispatcher(shared, props(false), liveHandler);

        dry.dispatch(signal("AAPL", TriggerType.PRICE_MOVE, T0));
        live.dispatch(signal("AAPL", TriggerType.NEWS, T0.plusSeconds(60)));
        TriggerSignal other = signal("MSFT", TriggerType.NEWS, T0.plusSeconds(60));
        live.dispatch(other);

        verify(liveHandler, times(1)).handle(any());
        verify(liveHandler).handle(other);
    }
}
