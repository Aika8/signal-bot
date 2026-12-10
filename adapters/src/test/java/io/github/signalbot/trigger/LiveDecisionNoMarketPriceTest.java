package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionEngine;
import io.github.signalbot.domain.port.EarningsCalendar;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PriceHistory;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.SizingInfo;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261205-10: a BUY is never priced at the model's {@code entry}. Without a market snapshot it is REJECTED
 * before the earnings calendar or the price history is asked; with one (last 100) it is sized and stopped from 100.
 * Numbers as in {@code LiveDecisionHandlerAtrTest}: USD/KZT 500, ATR 2 → stop 96, total 10 000 000 KZT → 49 shares.
 */
class LiveDecisionNoMarketPriceTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final BigDecimal MODEL_ENTRY = new BigDecimal("120");
    private static final BigDecimal TOTAL = new BigDecimal("10000000");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final PriceHistory history = mock(PriceHistory.class);
    private final EarningsCalendar calendar = mock(EarningsCalendar.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    LiveDecisionNoMarketPriceTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(SYMBOL, LiveDecisionHandler.ATR_BARS)).thenReturn(flatBars(30));
        when(calendar.upcoming(anyString(), any(), any())).thenReturn(List.of());
    }

    @Test
    void buyWithoutSnapshotIsRejectedBeforeAnySourceIsAsked() {
        givenContext(List.of(), null);
        Verdict claude = verdict(Action.BUY, "80");
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(same(claude), message.capture());
        assertTrue(message.getValue().startsWith("REJECTED: no market price"), message.getValue());
        verifyNoSubmit();
        verifyNoInteractions(history, calendar);
    }

    @Test
    void buyWithSnapshotWithoutLastPriceIsRejected() {
        givenContext(List.of(), new PriceSnapshot(SYMBOL, null, LAST, Instant.now()));
        Verdict claude = verdict(Action.BUY, "80");
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(same(claude), message.capture());
        assertTrue(message.getValue().startsWith("REJECTED: no market price"), message.getValue());
        verifyNoSubmit();
        verifyNoInteractions(history, calendar);
    }

    @Test
    void buyWithSnapshotIsSizedAndStoppedFromTheMarketPrice() {
        givenContext(List.of(), new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now()));
        when(engine.decide(any())).thenReturn(verdict(Action.BUY, "80"));

        handler().handle(signal);

        ArgumentCaptor<Verdict> submitted = ArgumentCaptor.forClass(Verdict.class);
        verify(executions).submit(submitted.capture(), eq(ExecutionSource.VERDICT), eq(LAST), any(SizingInfo.class));
        assertEquals(0, LAST.compareTo(submitted.getValue().entry()));
        assertEquals(0, new BigDecimal("96").compareTo(submitted.getValue().stop()));
        assertEquals(0, new BigDecimal("49").compareTo(submitted.getValue().quantity()));
        verify(notifier, never()).send(any(), any());
    }

    @Test
    void sellWithoutSnapshotIsSubmittedAsToday() {
        Position held = new Position(SYMBOL, null, Venue.US, new BigDecimal("5"), new BigDecimal("5"),
                new BigDecimal("110"), LAST, Ccy.USD, new BigDecimal("250000"), BigDecimal.ZERO, BigDecimal.ZERO,
                false, false, Instant.now().minus(Duration.ofDays(5)));
        givenContext(List.of(held), null);
        Verdict claude = verdict(Action.SELL, "5");
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal);

        verify(executions).submit(same(claude), eq(ExecutionSource.VERDICT), eq(MODEL_ENTRY));
        verify(history, never()).dailyBars(anyString(), anyInt());
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    private LiveDecisionHandler handler() {
        ObjectProvider<DecisionEngine> engines = mock(ObjectProvider.class);
        when(engines.getIfAvailable()).thenReturn(engine);
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        ObjectProvider<PriceHistory> histories = mock(ObjectProvider.class);
        when(histories.getIfAvailable()).thenReturn(history);
        ObjectProvider<EarningsCalendar> calendars = mock(ObjectProvider.class);
        when(calendars.getIfAvailable()).thenReturn(calendar);
        return new LiveDecisionHandler(engines, assembler, new RiskLimitEvaluator(RiskLimits.defaults()),
                notifiers, tradeQuery, dailyPnl, fx, executions, histories, RiskLimits.defaults(), fees,
                new RiskProperties(2), calendars, CLOCK);
    }

    private void givenContext(List<Position> positions, PriceSnapshot snapshot) {
        Portfolio portfolio = new Portfolio(positions, TOTAL, Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    /** The model wrote entry 120; the market (when known) says 100. */
    private static Verdict verdict(Action action, String quantity) {
        return new Verdict(SYMBOL, action, new BigDecimal(quantity), MODEL_ENTRY, null, null, 0.7, "test",
                Instant.now().plus(Duration.ofMinutes(15)));
    }

    /** Bars of close 100, high 101, low 99: every true range is 2, so ATR = 2. */
    private static List<DailyBar> flatBars(int count) {
        List<DailyBar> bars = new ArrayList<>();
        LocalDate day = LocalDate.of(2026, 10, 1);
        for (int i = 0; i < count; i++) {
            bars.add(new DailyBar(day.plusDays(i), LAST, new BigDecimal("101"), new BigDecimal("99"), LAST, 1000));
        }
        return bars;
    }
}
