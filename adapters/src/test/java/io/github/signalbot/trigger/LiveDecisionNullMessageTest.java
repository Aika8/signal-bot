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
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionEngine;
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
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261205-4: an exception without a message reaches the operator as its class name, never as "(null)"; an
 * exception with a message keeps today's text. Handler built as in {@code LiveDecisionEarningsBlackoutTest}.
 */
class LiveDecisionNullMessageTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final Clock WEDNESDAY_CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);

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

    LiveDecisionNullMessageTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(SYMBOL, LiveDecisionHandler.ATR_BARS)).thenReturn(flatBars(30));
        when(calendar.upcoming(anyString(), any(), any())).thenReturn(List.of());
        givenContext();
    }

    @Test
    void assemblerThrowingMessagelessNpeAlertsTheClassName() {
        when(assembler.assemble(any(), any(), any())).thenThrow(new NullPointerException());

        handler(0).handle(signal);

        verify(notifier).alert(SYMBOL, "NO VERDICT: context unavailable (NullPointerException)");
        verifyNoSubmit();
    }

    @Test
    void assemblerThrowingWithMessageAlertsTheMessage() {
        when(assembler.assemble(any(), any(), any())).thenThrow(new IllegalStateException("portfolio file missing"));

        handler(0).handle(signal);

        verify(notifier).alert(SYMBOL, "NO VERDICT: context unavailable (portfolio file missing)");
    }

    @Test
    void priceHistoryFailingWithBlankMessageRejectsWithTheClassName() {
        Verdict claude = buy();
        SourceFailureException blank = mock(SourceFailureException.class);
        when(blank.getMessage()).thenReturn("  ");
        when(history.dailyBars(anyString(), anyInt())).thenThrow(blank);

        handler(0).handle(signal);

        verify(notifier).send(same(claude), eq("REJECTED: no ATR: price history failed (SourceFailureException)"));
        verifyNoSubmit();
    }

    @Test
    void priceHistoryFailingWithMessageRejectsWithTheMessage() {
        Verdict claude = buy();
        when(history.dailyBars(anyString(), anyInt()))
                .thenThrow(new SourceFailureException("alpaca/bars", "HTTP 503"));

        handler(0).handle(signal);

        verify(notifier).send(same(claude), eq("REJECTED: no ATR: price history failed (alpaca/bars: HTTP 503)"));
        verifyNoSubmit();
    }

    @Test
    void earningsCalendarThrowingMessagelessExceptionRejectsWithTheClassName() {
        Verdict claude = buy();
        when(calendar.upcoming(anyString(), any(), any())).thenThrow(new IllegalStateException());

        handler(2).handle(signal);

        verify(notifier).send(same(claude), eq("REJECTED: earnings calendar unavailable (IllegalStateException)"));
        verifyNoSubmit();
    }

    @Test
    void earningsCalendarThrowingWithMessageRejectsWithTheMessage() {
        Verdict claude = buy();
        when(calendar.upcoming(anyString(), any(), any()))
                .thenThrow(new SourceFailureException("finnhub/earnings", "HTTP 500"));

        handler(2).handle(signal);

        verify(notifier).send(same(claude),
                eq("REJECTED: earnings calendar unavailable (finnhub/earnings: HTTP 500)"));
        verifyNoSubmit();
    }

    private Verdict buy() {
        Verdict claude = new Verdict(SYMBOL, Action.BUY, new BigDecimal("80"), new BigDecimal("101"), null, null, 0.7,
                "test", Instant.now().plus(Duration.ofMinutes(15)));
        when(engine.decide(any())).thenReturn(claude);
        return claude;
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    private LiveDecisionHandler handler(int blackoutDays) {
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
                new RiskProperties(blackoutDays), calendars, WEDNESDAY_CLOCK);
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
