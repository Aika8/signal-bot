package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.AtrWindow;
import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.application.trigger.TriggerType;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionEngine;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PriceHistory;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261205-6: the "no usable stop" and "no ATR" rejections carry the numbers behind them — the entry and ATR(14)
 * of a stop at or below zero (D-007), and how many daily bars came back against how many were asked for.
 */
class LiveDecisionStopNumbersTest {

    private static final String SYMBOL = "PENNY";
    private static final BigDecimal TOTAL = new BigDecimal("10000000");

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

    LiveDecisionStopNumbersTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
    }

    @Test
    void stopAtOrBelowZeroShowsEntryAndAtr() {
        // ATR stop 3.10 − 2 × 1.80 = −0.50.
        givenContext(new BigDecimal("3.10"), new BigDecimal("1.80"));
        Verdict claude = verdict(new BigDecimal("3.10"));
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal);

        verify(notifier).send(same(claude), contains("REJECTED: no usable stop: the stop would be at or below zero: "
                + "entry 3.1, ATR(14) 1.8 \u2014 the ATR stop (entry \u2212 2 \u00d7 ATR) is \u2264 0 (D-007)"));
        verifyNoSubmit();
    }

    @Test
    void tooFewBarsShowsHowManyCameBackAndHowManyWereAskedFor() {
        BigDecimal last = new BigDecimal("50");
        givenContext(last, null);
        when(history.dailyBars(SYMBOL, AtrWindow.BARS)).thenReturn(bars(9, last));
        Verdict claude = verdict(last);
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal);

        verify(notifier).send(same(claude),
                contains("REJECTED: no ATR: not enough daily bars for ATR(14): got 9 daily bars, asked for 30"));
        verifyNoSubmit();
    }

    @Test
    void emptyHistoryShowsZeroBars() {
        BigDecimal last = new BigDecimal("50");
        givenContext(last, null);
        when(history.dailyBars(SYMBOL, AtrWindow.BARS)).thenReturn(List.of());
        Verdict claude = verdict(last);
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal);

        verify(notifier).send(same(claude),
                contains("REJECTED: no ATR: not enough daily bars for ATR(14): got 0 daily bars, asked for 30"));
        verifyNoSubmit();
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    private LiveDecisionHandler handler() {
        ObjectProvider<PriceHistory> histories = mock(ObjectProvider.class);
        when(histories.getIfAvailable()).thenReturn(history);
        ObjectProvider<DecisionEngine> engines = mock(ObjectProvider.class);
        when(engines.getIfAvailable()).thenReturn(engine);
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        return new LiveDecisionHandler(engines, assembler, new RiskLimitEvaluator(RiskLimits.defaults()),
                notifiers, tradeQuery, dailyPnl, fx, executions, histories, RiskLimits.defaults(), fees);
    }

    private void givenContext(BigDecimal last, BigDecimal atr) {
        Portfolio portfolio = new Portfolio(List.of(), TOTAL, Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, last, last, Instant.now());
        BigDecimal cash = new BigDecimal("5000000");
        when(assembler.assemble(any(), any(), any())).thenReturn(new DecisionContext(SYMBOL, "news", portfolio,
                List.of(new CashBalance(Ccy.KZT, cash, cash, BigDecimal.ZERO)), List.of(), snapshot, null, true, atr));
    }

    private static Verdict verdict(BigDecimal entry) {
        return new Verdict(SYMBOL, Action.BUY, new BigDecimal("100"), entry, null, null, 0.7, "test",
                Instant.now().plus(Duration.ofMinutes(15)));
    }

    private static List<DailyBar> bars(int count, BigDecimal close) {
        List<DailyBar> bars = new ArrayList<>();
        LocalDate day = LocalDate.of(2026, 10, 1);
        for (int i = 0; i < count; i++) {
            bars.add(new DailyBar(day.plusDays(i), close, close.add(BigDecimal.ONE), close.subtract(BigDecimal.ONE),
                    close, 1000));
        }
        return bars;
    }
}
