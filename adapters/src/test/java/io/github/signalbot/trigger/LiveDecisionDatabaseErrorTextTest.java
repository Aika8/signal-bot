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
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261215-15: a Spring database exception reaches the operator as "database error: &lt;class&gt;", never with
 * its message (SQL, connection URL). Handler built as in {@code LiveDecisionLostVerdictTextTest}.
 */
class LiveDecisionDatabaseErrorTextTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);
    private static final String LOST_BUY = "NO VERDICT: Claude's BUY x5 was not handled (database error: "
            + "BadSqlGrammarException, details in the log); nothing was submitted and this verdict is dropped";

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    /** Thrown by the read of PENDING executions when set; every other call answers the defaults. */
    private RuntimeException pendingFailure;
    private final ExecutionService executions = mock(ExecutionService.class, invocation -> {
        if ("pending".equals(invocation.getMethod().getName()) && pendingFailure != null) {
            throw pendingFailure;
        }
        return RETURNS_DEFAULTS.answer(invocation);
    });
    private final PriceHistory history = mock(PriceHistory.class);
    private final EarningsCalendar calendar = mock(EarningsCalendar.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    LiveDecisionDatabaseErrorTextTest() {
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(anyString(), any(Integer.class))).thenReturn(flatBars(30));
        when(calendar.upcoming(anyString(), any(), any())).thenReturn(List.of());
    }

    @Test
    void badSqlFromThePendingReadShowsOnlyTheClass() {
        givenContext();
        verdict(Action.BUY, "5");
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        pendingFailure = badSql();

        handler().handle(signal);

        assertThat(alertText()).isEqualTo(LOST_BUY).doesNotContain("select").doesNotContain("secret_col");
        verifyNoSubmit();
    }

    @Test
    void badSqlFromTheDailyPnlReadShowsTheSameText() {
        givenContext();
        verdict(Action.BUY, "5");
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenThrow(badSql());

        handler().handle(signal);

        assertThat(alertText()).isEqualTo(LOST_BUY).doesNotContain("select").doesNotContain("secret_col");
        verifyNoSubmit();
    }

    @Test
    void connectionFailureFromTheAssemblerHidesTheUrl() {
        when(assembler.assemble(any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("jdbc:postgresql://secret-host/db"));

        handler().handle(signal);

        assertThat(alertText())
                .isEqualTo("NO VERDICT: context unavailable (database error: DataAccessResourceFailureException, "
                        + "details in the log)")
                .doesNotContain("secret-host");
        verifyNoSubmit();
    }

    private static BadSqlGrammarException badSql() {
        return new BadSqlGrammarException("PreparedStatementCallback", "select secret_col from executions",
                new SQLException("x"));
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

    private void givenContext() {
        Portfolio portfolio = new Portfolio(List.of(), new BigDecimal("10000000"),
                Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    /** Bars of close 100, high 101, low 99: ATR = 2, so a BUY gets past sizing to the limits. */
    private static List<DailyBar> flatBars(int count) {
        List<DailyBar> bars = new ArrayList<>();
        LocalDate day = LocalDate.of(2026, 10, 1);
        for (int i = 0; i < count; i++) {
            bars.add(new DailyBar(day.plusDays(i), LAST, new BigDecimal("101"), new BigDecimal("99"), LAST, 1000));
        }
        return bars;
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
                new RiskProperties(0), calendars, CLOCK);
    }
}
