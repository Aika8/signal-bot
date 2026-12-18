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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261218-13: the SELL checks compare the USD market price with the held row's avg entry, which is in the
 * row's own currency, so a live SELL of a symbol known to be held in another currency or on another venue is
 * REJECTED; a symbol held as US/USD, or with an unknown venue or currency, is submitted as before.
 * Five shares held at avg entry 100, market price 120.
 */
class LiveDecisionNonUsdHeldSellTest {

    private static final BigDecimal LAST = new BigDecimal("120");
    private static final BigDecimal FIVE = new BigDecimal("5");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-02T15:00:00Z"), ZoneOffset.UTC);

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

    LiveDecisionNonUsdHeldSellTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
    }

    @Test
    void sellOfSymbolHeldOnKaseGlobalInEurIsRejected() {
        givenContext("SAP", held("SAP", Venue.KASE_GLOBAL, Ccy.EUR));
        Verdict claude = sell("SAP");
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal("SAP"));

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(same(claude), message.capture());
        String text = message.getValue();
        assertTrue(text.startsWith("REJECTED:"), text);
        assertTrue(text.contains("KASE_GLOBAL"), text);
        assertTrue(text.contains("EUR"), text);
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
    }

    @Test
    void sellOfSymbolHeldAsUsUsdIsSubmitted() {
        givenContext("AAPL", held("AAPL", Venue.US, Ccy.USD));
        when(engine.decide(any())).thenReturn(sell("AAPL"));

        handler().handle(signal("AAPL"));

        assertSubmitted();
    }

    @Test
    void sellOfSymbolHeldWithUnknownVenueIsSubmitted() {
        givenContext("AAPL", held("AAPL", null, Ccy.USD));
        when(engine.decide(any())).thenReturn(sell("AAPL"));

        handler().handle(signal("AAPL"));

        assertSubmitted();
    }

    @Test
    void sellOfSymbolHeldWithUnknownCurrencyIsSubmitted() {
        givenContext("AAPL", held("AAPL", Venue.US, null));
        when(engine.decide(any())).thenReturn(sell("AAPL"));

        handler().handle(signal("AAPL"));

        assertSubmitted();
    }

    private void assertSubmitted() {
        ArgumentCaptor<Verdict> submitted = ArgumentCaptor.forClass(Verdict.class);
        verify(executions).submit(submitted.capture(), eq(ExecutionSource.VERDICT), eq(LAST));
        assertEquals(Action.SELL, submitted.getValue().action());
        assertEquals(0, FIVE.compareTo(submitted.getValue().quantity()));
        verify(notifier, never()).send(any(), any());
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
        when(calendars.getIfAvailable()).thenReturn(calendar);
        return new LiveDecisionHandler(engines, assembler, new RiskLimitEvaluator(RiskLimits.defaults()),
                notifiers, tradeQuery, dailyPnl, fx, executions, histories, RiskLimits.defaults(), fees,
                new RiskProperties(2), calendars, CLOCK);
    }

    private void givenContext(String symbol, Position position) {
        Portfolio portfolio = new Portfolio(List.of(position), new BigDecimal("10000000"),
                Map.of(Ccy.USD, new BigDecimal("500"), Ccy.EUR, new BigDecimal("550")), Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        PriceSnapshot snapshot = new PriceSnapshot(symbol, LAST, LAST, Instant.now());
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(symbol, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    /** Five shares at avg entry 100, held for five days. */
    private static Position held(String symbol, Venue venue, Ccy ccy) {
        return new Position(symbol, null, venue, FIVE, FIVE, new BigDecimal("100"), LAST, ccy,
                new BigDecimal("300000"), BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.now().minus(Duration.ofDays(5)));
    }

    private static TriggerSignal signal(String symbol) {
        return new TriggerSignal(symbol, TriggerType.NEWS, "news", Instant.now());
    }

    private static Verdict sell(String symbol) {
        return new Verdict(symbol, Action.SELL, FIVE, LAST, null, null, 0.7, "test",
                Instant.now().plus(Duration.ofMinutes(15)));
    }
}
