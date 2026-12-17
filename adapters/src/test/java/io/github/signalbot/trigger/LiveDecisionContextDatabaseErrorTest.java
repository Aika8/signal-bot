package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.CashReader;
import io.github.signalbot.domain.port.DecisionEngine;
import io.github.signalbot.domain.port.EarningsCalendar;
import io.github.signalbot.domain.port.MarketDataFeed;
import io.github.signalbot.domain.port.NewsFeed;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.PriceHistory;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.BadSqlGrammarException;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261217-17: a database exception wrapped by a real {@link ContextAssembler} into a
 * {@link SourceFailureException} still reaches the operator as "database error: &lt;class&gt;", never with its SQL.
 */
class LiveDecisionContextDatabaseErrorTest {

    private static final String SYMBOL = "AAPL";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);

    private final PortfolioReader portfolio = mock(PortfolioReader.class);
    private final CashReader cash = mock(CashReader.class);
    private final MarketDataFeed market = mock(MarketDataFeed.class);
    private final NewsFeed news = mock(NewsFeed.class);
    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    @Test
    void badSqlFromThePortfolioReaderShowsOnlyTheClass() {
        when(portfolio.read()).thenThrow(new BadSqlGrammarException("PreparedStatementCallback",
                "select secret_col from paper_position", new SQLException("x")));
        when(cash.read()).thenReturn(List.of());

        handler().handle(signal);

        assertThat(alertText())
                .isEqualTo("NO VERDICT: context unavailable (database error: BadSqlGrammarException, "
                        + "details in the log)")
                .doesNotContain("select")
                .doesNotContain("secret_col");
        verifyNoDecisionOrSubmit();
    }

    @Test
    void feedFailureKeepsItsText() {
        when(portfolio.read()).thenReturn(new Portfolio(List.of(), BigDecimal.TEN, Map.of(), Instant.now()));
        when(cash.read()).thenReturn(List.of());
        when(market.snapshot(SYMBOL)).thenThrow(new SourceFailureException("alpaca", "HTTP 503"));

        handler().handle(signal);

        assertThat(alertText()).isEqualTo("NO VERDICT: context unavailable (alpaca: HTTP 503)");
        verifyNoDecisionOrSubmit();
    }

    private String alertText() {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(notifier, times(1)).alert(eq(SYMBOL), text.capture());
        return text.getValue();
    }

    private void verifyNoDecisionOrSubmit() {
        verify(engine, never()).decide(any());
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    private LiveDecisionHandler handler() {
        ContextAssembler assembler = new ContextAssembler(portfolio, cash, provider(market), provider(news));
        return new LiveDecisionHandler(provider(engine), assembler, new RiskLimitEvaluator(RiskLimits.defaults()),
                provider(notifier), mock(TradeQueryStore.class), mock(DailyPnlStore.class), fx, executions,
                provider(mock(PriceHistory.class)), RiskLimits.defaults(), fees, new RiskProperties(0),
                provider(mock(EarningsCalendar.class)), CLOCK);
    }
}
