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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261210-7: a failure after Claude's verdict (pending read, limits, submit) reaches the operator as a
 * {@code NO VERDICT:} alert instead of escaping {@code handle}. Handler built as in
 * {@code LiveDecisionNullMessageTest}.
 */
class LiveDecisionAfterVerdictFailureTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final Clock WEDNESDAY_CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    /** Thrown by the "pending" read when set; otherwise it returns no rows. */
    private RuntimeException pendingFailure;
    private final ExecutionService executions = mock(ExecutionService.class, invocation -> {
        if (!"pending".equals(invocation.getMethod().getName())) {
            return RETURNS_DEFAULTS.answer(invocation);
        }
        if (pendingFailure != null) {
            throw pendingFailure;
        }
        return List.of();
    });
    private final PriceHistory history = mock(PriceHistory.class);
    private final EarningsCalendar calendar = mock(EarningsCalendar.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    LiveDecisionAfterVerdictFailureTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(anyString(), any(Integer.class))).thenReturn(flatBars(30));
        when(calendar.upcoming(anyString(), any(), any())).thenReturn(List.of());
    }

    @Test
    void pendingReadFailingAfterABuyVerdictAlertsTheOperator() {
        givenContext(List.of());
        verdict(Action.BUY, "80");
        pendingFailure = new IllegalStateException("db down");

        assertThatCode(() -> handler().handle(signal)).doesNotThrowAnyException();

        assertThat(alertText()).startsWith("NO VERDICT:").contains("db down");
        verifyNoSubmit();
    }

    @Test
    void submitFailingForABuyAlertsTheOperator() {
        givenContext(List.of());
        verdict(Action.BUY, "80");
        doThrow(new IllegalStateException("db down")).when(executions).submit(any(), any(), any(), any());

        assertThatCode(() -> handler().handle(signal)).doesNotThrowAnyException();

        assertThat(alertText()).startsWith("NO VERDICT:").contains("db down");
        verify(executions, never()).submit(any(), any(), any());
    }

    @Test
    void submitFailingForASellAlertsTheOperator() {
        givenContext(List.of(held("10")));
        verdict(Action.SELL, "5");
        doThrow(new IllegalStateException("db down")).when(executions).submit(any(), any(), any());

        assertThatCode(() -> handler().handle(signal)).doesNotThrowAnyException();

        assertThat(alertText()).startsWith("NO VERDICT:").contains("db down");
    }

    @Test
    void tradeCountFailingForASellOfAHeldSymbolAlertsTheOperator() {
        givenContext(List.of(held("10")));
        verdict(Action.SELL, "5");
        when(tradeQuery.countBetween(any(), any())).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> handler().handle(signal)).doesNotThrowAnyException();

        assertThat(alertText()).startsWith("NO VERDICT:").contains("db down");
        verifyNoSubmit();
    }

    @Test
    void messagelessFailureAlertsTheClassName() {
        givenContext(List.of());
        verdict(Action.BUY, "80");
        pendingFailure = new IllegalStateException();

        assertThatCode(() -> handler().handle(signal)).doesNotThrowAnyException();

        assertThat(alertText()).startsWith("NO VERDICT:").contains("IllegalStateException").doesNotContain("null");
        verifyNoSubmit();
    }

    private String alertText() {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(notifier, times(1)).alert(eq(SYMBOL), text.capture());
        return text.getValue();
    }

    private void verdict(Action action, String quantity) {
        when(engine.decide(any())).thenReturn(new Verdict(SYMBOL, action, new BigDecimal(quantity),
                new BigDecimal("101"), null, null, 0.7, "test", Instant.now().plus(Duration.ofMinutes(15))));
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    private LiveDecisionHandler handler() {
        @SuppressWarnings("unchecked")
        ObjectProvider<PriceHistory> histories = mock(ObjectProvider.class);
        when(histories.getIfAvailable()).thenReturn(history);
        @SuppressWarnings("unchecked")
        ObjectProvider<EarningsCalendar> calendars = mock(ObjectProvider.class);
        when(calendars.getIfAvailable()).thenReturn(calendar);
        @SuppressWarnings("unchecked")
        ObjectProvider<DecisionEngine> engines = mock(ObjectProvider.class);
        when(engines.getIfAvailable()).thenReturn(engine);
        @SuppressWarnings("unchecked")
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        return new LiveDecisionHandler(engines, assembler, new RiskLimitEvaluator(RiskLimits.defaults()),
                notifiers, tradeQuery, dailyPnl, fx, executions, histories, RiskLimits.defaults(), fees,
                new RiskProperties(0), calendars, WEDNESDAY_CLOCK);
    }

    private static Position held(String quantity) {
        BigDecimal q = new BigDecimal(quantity);
        return new Position(SYMBOL, null, Venue.US, q, q, LAST, LAST, Ccy.USD, new BigDecimal("500000"),
                BigDecimal.ZERO, BigDecimal.ZERO, false, false, Instant.now());
    }

    private void givenContext(List<Position> positions) {
        Portfolio portfolio = new Portfolio(positions, new BigDecimal("10000000"),
                Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    /** Bars of close 100, high 101, low 99: ATR = 2. */
    private static List<DailyBar> flatBars(int count) {
        List<DailyBar> bars = new ArrayList<>();
        LocalDate day = LocalDate.of(2026, 10, 1);
        for (int i = 0; i < count; i++) {
            bars.add(new DailyBar(day.plusDays(i), LAST, new BigDecimal("101"), new BigDecimal("99"), LAST, 1000));
        }
        return bars;
    }
}
