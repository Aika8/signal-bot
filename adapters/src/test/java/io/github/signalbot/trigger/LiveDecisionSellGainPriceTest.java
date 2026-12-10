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
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A gain-taking SELL's holding-period check uses the price the SELL is submitted at — the market price first — not the
 * model's {@code entry} (D-009, AUTO-20261205-14). With no snapshot the verdict's entry stays the fallback. Handler
 * built as in {@code LiveDecisionEarningsBlackoutTest}.
 */
class LiveDecisionSellGainPriceTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal AVG_ENTRY = new BigDecimal("100");
    private static final BigDecimal LAST = new BigDecimal("110");
    private static final BigDecimal MODEL_ENTRY = new BigDecimal("95");
    private static final BigDecimal QTY = new BigDecimal("5");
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

    LiveDecisionSellGainPriceTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
    }

    @Test
    void gainTakingSellHeldFiveHoursIsRejectedEvenWhenTheModelEntryIsBelowTheAverage() {
        givenContext(Duration.ofHours(5), LAST);
        Verdict claude = decideSell(MODEL_ENTRY);

        handler().handle(signal);

        verify(notifier).send(same(claude), argThat(m -> m.startsWith("REJECTED: ") && m.contains("holding period")));
        verifyNoSubmit();
    }

    @Test
    void gainTakingSellHeldTwentyFiveHoursIsSubmittedAtTheMarketPrice() {
        givenContext(Duration.ofHours(25), LAST);
        Verdict claude = decideSell(MODEL_ENTRY);

        handler().handle(signal);

        verify(executions).submit(same(claude), eq(ExecutionSource.VERDICT), eq(LAST));
        verify(notifier, never()).send(any(), any());
    }

    @Test
    void withoutASnapshotTheModelEntryAboveTheAverageStillCountsAsAGain() {
        givenContext(Duration.ofHours(5), null);
        Verdict claude = decideSell(new BigDecimal("110"));

        handler().handle(signal);

        verify(notifier).send(same(claude), argThat(m -> m.startsWith("REJECTED: ") && m.contains("holding period")));
        verifyNoSubmit();
    }

    @Test
    void withoutASnapshotTheModelEntryBelowTheAverageIsALossCuttingSell() {
        givenContext(Duration.ofHours(5), null);
        Verdict claude = decideSell(MODEL_ENTRY);

        handler().handle(signal);

        verify(executions).submit(same(claude), eq(ExecutionSource.VERDICT), eq(MODEL_ENTRY));
        verify(notifier, never()).send(any(), any());
    }

    private Verdict decideSell(BigDecimal entry) {
        Verdict claude = new Verdict(SYMBOL, Action.SELL, QTY, entry, null, null, 0.7, "test",
                Instant.now().plus(Duration.ofMinutes(15)));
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

    /** One held AAPL position at average entry 100, opened {@code heldFor} ago (relative to the wall clock). */
    private void givenContext(Duration heldFor, BigDecimal last) {
        BigDecimal mark = last != null ? last : AVG_ENTRY;
        Position held = new Position(SYMBOL, null, Venue.US, QTY, QTY, AVG_ENTRY, mark, Ccy.USD,
                mark.multiply(QTY).multiply(new BigDecimal("500")), BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.now().minus(heldFor));
        Portfolio portfolio = new Portfolio(List.of(held), TOTAL, Map.of(Ccy.USD, new BigDecimal("500")),
                Instant.now());
        PriceSnapshot snapshot = last == null ? null : new PriceSnapshot(SYMBOL, last, last, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true));
    }
}
