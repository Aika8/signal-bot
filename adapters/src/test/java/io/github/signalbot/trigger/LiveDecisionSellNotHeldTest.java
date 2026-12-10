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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A SELL of a symbol the portfolio does not hold is REJECTED before it is submitted (D-001, AUTO-20261205-13): it
 * never becomes a PENDING row that later fails with "No position to sell". Handler built as in
 * {@code LiveDecisionEarningsBlackoutTest}.
 */
class LiveDecisionSellNotHeldTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final BigDecimal TOTAL = new BigDecimal("10000000");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final PriceHistory history = mock(PriceHistory.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    LiveDecisionSellNotHeldTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(SYMBOL, LiveDecisionHandler.ATR_BARS)).thenReturn(flatBars(30));
    }

    @Test
    void sellWithNoPositionsIsRejectedAndNeverSubmitted() {
        givenContext(List.of());
        Verdict claude = decide(Action.SELL, "5");

        handler().handle(signal);

        verify(notifier).send(same(claude), eq("REJECTED: nothing held to sell"));
        verifyNoSubmit();
    }

    @Test
    void sellOfASymbolNotAmongThePositionsIsRejected() {
        givenContext(List.of(position("MSFT", "5")));
        Verdict claude = decide(Action.SELL, "5");

        handler().handle(signal);

        verify(notifier).send(same(claude), eq("REJECTED: nothing held to sell"));
        verifyNoSubmit();
    }

    @Test
    void sellOfAZeroQuantityPositionIsRejected() {
        givenContext(List.of(position(SYMBOL, "0")));
        Verdict claude = decide(Action.SELL, "5");

        handler().handle(signal);

        verify(notifier).send(same(claude), eq("REJECTED: nothing held to sell"));
        verifyNoSubmit();
    }

    @Test
    void sellWithoutAPortfolioIsRejected() {
        givenContext(null);
        Verdict claude = decide(Action.SELL, "5");

        handler().handle(signal);

        verify(notifier).send(same(claude), eq("REJECTED: nothing held to sell"));
        verifyNoSubmit();
    }

    @Test
    void sellOfAHeldSymbolIsSubmittedAsBefore() {
        givenContext(List.of(position(SYMBOL, "5")));
        Verdict claude = decide(Action.SELL, "5");

        handler().handle(signal);

        verify(executions).submit(same(claude), eq(ExecutionSource.VERDICT), eq(LAST));
        verify(notifier, never()).send(any(), any());
    }

    @Test
    void holdIsUnchanged() {
        givenContext(List.of());
        Verdict claude = decide(Action.HOLD, "0");

        handler().handle(signal);

        verify(notifier).send(same(claude), eq("HOLD"));
        verifyNoSubmit();
    }

    @Test
    void buyOfANotHeldSymbolIsStillSubmitted() {
        givenContext(List.of());
        decide(Action.BUY, "80");

        handler().handle(signal);

        verify(executions).submit(any(Verdict.class), eq(ExecutionSource.VERDICT), eq(LAST), any(SizingInfo.class));
        verify(notifier, never()).send(any(), any());
    }

    private Verdict decide(Action action, String quantity) {
        Verdict claude = new Verdict(SYMBOL, action, new BigDecimal(quantity), new BigDecimal("101"), null, null, 0.7,
                "test", Instant.now().plus(Duration.ofMinutes(15)));
        when(engine.decide(any())).thenReturn(claude);
        return claude;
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
        when(calendars.getIfAvailable()).thenReturn(null);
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

    private void givenContext(List<Position> positions) {
        Portfolio portfolio = positions == null ? null
                : new Portfolio(positions, TOTAL, Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    private static Position position(String symbol, String quantity) {
        BigDecimal qty = new BigDecimal(quantity);
        return new Position(symbol, null, Venue.US, qty, qty, new BigDecimal("120"), LAST, Ccy.USD,
                LAST.multiply(qty).multiply(new BigDecimal("500")), BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.now().minus(Duration.ofDays(5)));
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
