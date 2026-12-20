package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.RiskContext;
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
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261201-7: the live risk limits read the injected clock (D-006), not the wall clock.
 *
 * <p>The fixed clock is 2026-12-02T19:30:00Z, which is already 00:30 on 3 December in Almaty: the day window of the
 * trade limit and the daily loss stop must be 3 December in Almaty, and the holding period's "now" the clock's
 * instant. Sizing as in {@code LiveDecisionEarningsBlackoutTest}: USD/KZT 500, ATR 2, entry 100 → 49 shares.
 */
class LiveDecisionRiskClockTest {

    private static final String SYMBOL = "AAPL";
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final BigDecimal LAST = new BigDecimal("100");
    private static final BigDecimal TOTAL = new BigDecimal("10000000");
    private static final Instant NOW = Instant.parse("2026-12-02T19:30:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final LocalDate ALMATY_DAY = LocalDate.of(2026, 12, 3);

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final PriceHistory history = mock(PriceHistory.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final RiskLimitEvaluator evaluator = spy(new RiskLimitEvaluator(RiskLimits.defaults()));
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", NOW);

    LiveDecisionRiskClockTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(SYMBOL, LiveDecisionHandler.ATR_BARS)).thenReturn(flatBars(30));
        Portfolio portfolio = new Portfolio(List.of(), TOTAL, Map.of(Ccy.USD, new BigDecimal("500")), NOW);
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, NOW);
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
        when(engine.decide(any())).thenReturn(new Verdict(SYMBOL, Action.BUY, new BigDecimal("80"),
                new BigDecimal("101"), null, null, 0.7, "test", NOW.plus(Duration.ofMinutes(15))));
    }

    @Test
    void tradeLimitDayWindowIsTheClocksAlmatyDay() {
        handler().handle(signal);

        verify(tradeQuery).countBetween(ALMATY_DAY.atStartOfDay(ALMATY).toInstant(),
                ALMATY_DAY.plusDays(1).atStartOfDay(ALMATY).toInstant());
        assertSubmitted();
    }

    @Test
    void dailyLossStopReadsTheClocksAlmatyDate() {
        handler().handle(signal);

        verify(dailyPnl).realizedOn(ALMATY_DAY);
    }

    @Test
    void holdingPeriodNowIsTheClocksInstant() {
        handler().handle(signal);

        ArgumentCaptor<RiskContext> ctx = ArgumentCaptor.forClass(RiskContext.class);
        verify(evaluator).evaluate(any(Verdict.class), ctx.capture());
        assertEquals(NOW, ctx.getValue().now());
    }

    private void assertSubmitted() {
        ArgumentCaptor<Verdict> submitted = ArgumentCaptor.forClass(Verdict.class);
        verify(executions).submit(submitted.capture(), eq(ExecutionSource.VERDICT), eq(LAST), any(SizingInfo.class));
        assertEquals(0, new BigDecimal("49").compareTo(submitted.getValue().quantity()));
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
        when(calendars.getIfAvailable()).thenReturn(null);
        return new LiveDecisionHandler(engines, assembler, evaluator, notifiers, tradeQuery, dailyPnl, fx, executions,
                histories, RiskLimits.defaults(), fees, RiskProperties.blackoutOff(), calendars, CLOCK);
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
