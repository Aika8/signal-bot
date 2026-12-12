package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.RejectionReason;
import io.github.signalbot.application.risk.RiskDecision;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SB-222: on the live path a HOLD, a verdict rejected by the risk limits and a missing decision engine never reach
 * {@code ExecutionService.submit}; a SELL the limits allow is submitted exactly once with source VERDICT. Only HOLD and
 * SELL verdicts (the BUY path is covered elsewhere). The risk evaluator is a mock, so the outcome does not depend on
 * the starting values of the limits (D-005).
 */
class LiveDecisionNoSubmitTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final BigDecimal TOTAL = new BigDecimal("10000000");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final RiskLimitEvaluator riskEvaluator = mock(RiskLimitEvaluator.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    LiveDecisionNoSubmitTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        // ExecutionService.pending is unstubbed: a Mockito mock returns an empty list (no PENDING executions).
        givenContextHolding("10");
    }

    @Test
    void holdNotifiesHoldAndNeverSubmits() {
        Verdict hold = decide(Action.HOLD, "0");

        handler(engine).handle(signal);

        verify(notifier).send(same(hold), eq("HOLD"));
        verify(riskEvaluator, never()).evaluate(any(), any());
        verifyNoSubmit();
    }

    @Test
    void sellRejectedByLimitsNotifiesRejectedAndNeverSubmits() {
        Verdict sell = decide(Action.SELL, "5");
        when(riskEvaluator.evaluate(any(), any())).thenReturn(
                RiskDecision.reject(RejectionReason.MIN_HOLDING_PERIOD, "holding period not reached"));

        handler(engine).handle(signal);

        verify(notifier).send(same(sell), eq("REJECTED: holding period not reached"));
        verifyNoSubmit();
    }

    @Test
    void noEngineBeanAssemblesNoContextAndNeverSubmits() {
        handler(null).handle(signal);

        verifyNoInteractions(assembler, riskEvaluator, notifier);
        verifyNoSubmit();
    }

    @Test
    void sellAllowedByLimitsIsSubmittedOnceWithSourceVerdict() {
        Verdict sell = decide(Action.SELL, "5");
        when(riskEvaluator.evaluate(any(), any())).thenReturn(RiskDecision.allow());

        handler(engine).handle(signal);

        ArgumentCaptor<ExecutionSource> source = ArgumentCaptor.forClass(ExecutionSource.class);
        verify(executions, times(1)).submit(same(sell), source.capture(), eq(LAST));
        assertEquals(ExecutionSource.VERDICT, source.getValue());
        verify(executions, never()).submit(any(), any(), any(), any());
        verify(notifier, never()).send(any(), any());
        verify(notifier, never()).alert(any(), any());
    }

    private Verdict decide(Action action, String quantity) {
        Verdict verdict = new Verdict(SYMBOL, action, new BigDecimal(quantity), new BigDecimal("101"), null, null, 0.7,
                "test", Instant.now().plus(Duration.ofMinutes(15)));
        when(engine.decide(any())).thenReturn(verdict);
        return verdict;
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    private LiveDecisionHandler handler(DecisionEngine engineBean) {
        @SuppressWarnings("unchecked")
        ObjectProvider<DecisionEngine> engines = mock(ObjectProvider.class);
        when(engines.getIfAvailable()).thenReturn(engineBean);
        @SuppressWarnings("unchecked")
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        @SuppressWarnings("unchecked")
        ObjectProvider<PriceHistory> histories = mock(ObjectProvider.class);
        when(histories.getIfAvailable()).thenReturn(null);
        @SuppressWarnings("unchecked")
        ObjectProvider<EarningsCalendar> calendars = mock(ObjectProvider.class);
        when(calendars.getIfAvailable()).thenReturn(null);
        return new LiveDecisionHandler(engines, assembler, riskEvaluator, notifiers, tradeQuery, dailyPnl, fx,
                executions, histories, RiskLimits.defaults(), fees, new RiskProperties(0), calendars, CLOCK);
    }

    private void givenContextHolding(String quantity) {
        BigDecimal qty = new BigDecimal(quantity);
        Position held = new Position(SYMBOL, null, Venue.US, qty, qty, new BigDecimal("90"), LAST, Ccy.USD,
                LAST.multiply(qty).multiply(new BigDecimal("500")), BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.now().minus(Duration.ofDays(5)));
        Portfolio portfolio = new Portfolio(List.of(held), TOTAL, Map.of(Ccy.USD, new BigDecimal("500")),
                Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }
}
