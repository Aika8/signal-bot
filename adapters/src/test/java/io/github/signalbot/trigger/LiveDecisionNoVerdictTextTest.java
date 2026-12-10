package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.port.DecisionEngine;
import io.github.signalbot.domain.port.DecisionFailedException;
import io.github.signalbot.domain.port.EarningsCalendar;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PriceHistory;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261209-2: the "NO VERDICT" alert names the exception class when the exception carries no message, and keeps
 * today's text when it does. The fix itself landed with AUTO-20261205-4 ({@code LiveDecisionHandler.describe}); this
 * file pins the three alert texts the task lists, including the decision-engine path.
 */
class LiveDecisionNoVerdictTextTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    @Test
    void assemblerThrowingMessagelessNpeAlertsTheClassName() {
        when(assembler.assemble(any(), any(), any())).thenThrow(new NullPointerException());

        handler().handle(signal);

        verify(notifier).alert(SYMBOL, "NO VERDICT: context unavailable (NullPointerException)");
        verify(notifier, never()).alert(anyString(), contains("(null)"));
        verify(engine, never()).decide(any());
        verifyNoSubmit();
    }

    @Test
    void assemblerSourceFailureWithMessageAlertsTheMessage() {
        when(assembler.assemble(any(), any(), any()))
                .thenThrow(new SourceFailureException("alpaca/snapshot", "HTTP 503"));

        handler().handle(signal);

        verify(notifier).alert(SYMBOL, "NO VERDICT: context unavailable (alpaca/snapshot: HTTP 503)");
        verifyNoSubmit();
    }

    @Test
    void engineDecisionFailedWithMessageAlertsTheMessage() {
        givenContext();
        when(engine.decide(any())).thenThrow(new DecisionFailedException("claude: malformed JSON"));

        handler().handle(signal);

        verify(notifier).alert(SYMBOL, "NO VERDICT: decision failed (claude: malformed JSON)");
        verifyNoSubmit();
    }

    @Test
    void engineDecisionFailedWithoutMessageAlertsTheClassName() {
        givenContext();
        when(engine.decide(any())).thenThrow(new DecisionFailedException(null));

        handler().handle(signal);

        verify(notifier).alert(SYMBOL, "NO VERDICT: decision failed (DecisionFailedException)");
        verifyNoSubmit();
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    private void givenContext() {
        Portfolio portfolio = new Portfolio(List.of(), new BigDecimal("10000000"),
                Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    private LiveDecisionHandler handler() {
        @SuppressWarnings("unchecked")
        ObjectProvider<PriceHistory> histories = mock(ObjectProvider.class);
        when(histories.getIfAvailable()).thenReturn(mock(PriceHistory.class));
        @SuppressWarnings("unchecked")
        ObjectProvider<EarningsCalendar> calendars = mock(ObjectProvider.class);
        when(calendars.getIfAvailable()).thenReturn(mock(EarningsCalendar.class));
        @SuppressWarnings("unchecked")
        ObjectProvider<DecisionEngine> engines = mock(ObjectProvider.class);
        when(engines.getIfAvailable()).thenReturn(engine);
        @SuppressWarnings("unchecked")
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        return new LiveDecisionHandler(engines, assembler, new RiskLimitEvaluator(RiskLimits.defaults()),
                notifiers, mock(TradeQueryStore.class), mock(DailyPnlStore.class), fx, executions, histories,
                RiskLimits.defaults(), fees, new RiskProperties(0), calendars,
                Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC));
    }
}
