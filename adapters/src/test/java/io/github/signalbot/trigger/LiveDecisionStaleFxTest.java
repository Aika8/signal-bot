package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.FxSourceProperties;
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
import io.github.signalbot.fx.FxRateSource;
import io.github.signalbot.fx.FxSnapshot;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Only sizing a new BUY asks how old the FX rate is (D-016). Sizing numbers as in {@code LiveDecisionHandlerAtrTest}:
 * USD/KZT 500, ATR 2, entry 100, total 10 000 000 KZT → 49 shares.
 */
class LiveDecisionStaleFxTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final BigDecimal TOTAL = new BigDecimal("10000000");
    private static final String STALE = "FX rate is stale: the last NBK rate is for 2026-12-22, more than 5 days ago";

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final PriceHistory history = mock(PriceHistory.class);
    private final EarningsCalendar calendar = mock(EarningsCalendar.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final FeeModel fees = new FeeModel(
            new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550"))), new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    LiveDecisionStaleFxTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(SYMBOL, LiveDecisionHandler.ATR_BARS)).thenReturn(flatBars(30));
        givenContext(List.of());
    }

    @Test
    void aBuyOnAFreshRateIsSized() {
        buy();

        handler(null).handle(signal);

        assertSubmittedWith49Shares();
    }

    @Test
    void aBuyOnAStaleRateIsRejectedWithTheDateBeforeAnyOtherCall() {
        Verdict claude = buy();

        handler(STALE).handle(signal);

        verify(notifier).send(same(claude), contains("REJECTED: " + STALE));
        verifyNoSubmit();
        verifyNoInteractions(calendar, history);
    }

    @Test
    void aSellOnAStaleRateIsSubmitted() {
        Position held = new Position(SYMBOL, null, Venue.US, new BigDecimal("5"), new BigDecimal("5"),
                new BigDecimal("120"), LAST, Ccy.USD, new BigDecimal("250000"), BigDecimal.ZERO, BigDecimal.ZERO,
                false, false, Instant.now().minus(Duration.ofDays(5)));
        givenContext(List.of(held));
        Verdict claude = verdict(Action.SELL, "5");
        when(engine.decide(any())).thenReturn(claude);

        handler(STALE).handle(signal);

        verify(executions).submit(same(claude), eq(ExecutionSource.VERDICT), eq(LAST));
        verify(notifier, never()).send(any(), any());
    }

    @Test
    void aHoldOnAStaleRateIsReported() {
        Verdict hold = verdict(Action.HOLD, "0");
        when(engine.decide(any())).thenReturn(hold);

        handler(STALE).handle(signal);

        verify(notifier).send(same(hold), eq("HOLD"));
    }

    private Verdict buy() {
        Verdict claude = verdict(Action.BUY, "80");
        when(engine.decide(any())).thenReturn(claude);
        return claude;
    }

    private void assertSubmittedWith49Shares() {
        ArgumentCaptor<Verdict> submitted = ArgumentCaptor.forClass(Verdict.class);
        verify(executions).submit(submitted.capture(), eq(ExecutionSource.VERDICT), eq(LAST), any(SizingInfo.class));
        assertEquals(Action.BUY, submitted.getValue().action());
        assertEquals(0, new BigDecimal("49").compareTo(submitted.getValue().quantity()));
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    private LiveDecisionHandler handler(String staleReason) {
        FxRateSource source = mock(FxRateSource.class);
        when(source.current()).thenReturn(new FxSnapshot(new BigDecimal("500"), new BigDecimal("550"),
                LocalDate.of(2026, 12, 22), FxSnapshot.NBK));
        when(source.staleReason()).thenReturn(Optional.ofNullable(staleReason));
        @SuppressWarnings("unchecked")
        ObjectProvider<FxRateSource> sources = mock(ObjectProvider.class);
        when(sources.getIfAvailable()).thenReturn(source);
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("525"), new BigDecimal("565")),
                new FxSourceProperties(FxSourceProperties.Source.NBK, 5, "http://unused.test"), sources);
        @SuppressWarnings("unchecked")
        ObjectProvider<PriceHistory> histories = mock(ObjectProvider.class);
        when(histories.getIfAvailable()).thenReturn(history);
        @SuppressWarnings("unchecked")
        ObjectProvider<EarningsCalendar> calendars = mock(ObjectProvider.class);
        when(calendars.getIfAvailable()).thenReturn(calendar);
        return new LiveDecisionHandler(engines(), assembler, new RiskLimitEvaluator(RiskLimits.defaults()),
                notifiers(), tradeQuery, dailyPnl, fx, executions, histories, RiskLimits.defaults(), fees,
                new RiskProperties(2), calendars, Clock.systemUTC());
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<DecisionEngine> engines() {
        ObjectProvider<DecisionEngine> engines = mock(ObjectProvider.class);
        when(engines.getIfAvailable()).thenReturn(engine);
        return engines;
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<Notifier> notifiers() {
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        return notifiers;
    }

    private void givenContext(List<Position> positions) {
        Portfolio portfolio = new Portfolio(positions, TOTAL, Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    private static Verdict verdict(Action action, String quantity) {
        return new Verdict(SYMBOL, action, new BigDecimal(quantity), new BigDecimal("101"), null, null, 0.7, "test",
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
