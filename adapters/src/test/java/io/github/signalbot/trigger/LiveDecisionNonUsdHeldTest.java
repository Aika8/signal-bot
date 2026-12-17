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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261217-15: the live path sizes every BUY in USD with US fees, so a BUY of a symbol held in another currency
 * or on another venue is REJECTED before any source is asked; a symbol held as US/USD, or not held, is sized and
 * submitted as before. Market price 120, FX 500 KZT/USD and 550 KZT/EUR, ATR 2, total 10 000 000 KZT.
 */
class LiveDecisionNonUsdHeldTest {

    private static final BigDecimal LAST = new BigDecimal("120");
    private static final BigDecimal TOTAL = new BigDecimal("10000000");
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

    LiveDecisionNonUsdHeldTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
        when(history.dailyBars(anyString(), eq(LiveDecisionHandler.ATR_BARS))).thenReturn(flatBars(30));
        when(calendar.upcoming(anyString(), any(), any())).thenReturn(List.of());
    }

    @Test
    void buyOfSymbolHeldOnKaseGlobalInEurIsRejected() {
        givenContext("SAP", List.of(held("SAP", Venue.KASE_GLOBAL, Ccy.EUR)));
        Verdict claude = verdict("SAP");
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal("SAP"));

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(same(claude), message.capture());
        String text = message.getValue();
        assertTrue(text.startsWith("REJECTED:"), text);
        assertTrue(text.contains("KASE_GLOBAL"), text);
        assertTrue(text.contains("EUR"), text);
        verifyNoSubmit();
        verifyNoInteractions(history, calendar);
    }

    @Test
    void buyOfSymbolHeldInUsdOnAnotherVenueIsRejected() {
        givenContext("SAP", List.of(held("SAP", Venue.KASE_GLOBAL, Ccy.USD)));
        Verdict claude = verdict("SAP");
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal("SAP"));

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(same(claude), message.capture());
        assertTrue(message.getValue().startsWith("REJECTED:"), message.getValue());
        assertTrue(message.getValue().contains("KASE_GLOBAL"), message.getValue());
        verifyNoSubmit();
    }

    @Test
    void buyOfSymbolHeldWithUnknownCurrencyIsRejected() {
        givenContext("SAP", List.of(held("SAP", Venue.US, null)));
        Verdict claude = verdict("SAP");
        when(engine.decide(any())).thenReturn(claude);

        handler().handle(signal("SAP"));

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(same(claude), message.capture());
        assertTrue(message.getValue().startsWith("REJECTED:"), message.getValue());
        verifyNoSubmit();
    }

    @Test
    void buyOfSymbolHeldAsUsUsdIsSubmittedAsSized() {
        givenContext("AAPL", List.of(held("AAPL", Venue.US, Ccy.USD)));
        when(engine.decide(any())).thenReturn(verdict("AAPL"));

        handler().handle(signal("AAPL"));

        assertSubmittedFromMarketPrice();
    }

    @Test
    void buyOfSymbolNotHeldIsSubmittedAsSized() {
        givenContext("AAPL", List.of(held("SAP", Venue.KASE_GLOBAL, Ccy.EUR)));
        when(engine.decide(any())).thenReturn(verdict("AAPL"));

        handler().handle(signal("AAPL"));

        assertSubmittedFromMarketPrice();
    }

    private void assertSubmittedFromMarketPrice() {
        ArgumentCaptor<Verdict> submitted = ArgumentCaptor.forClass(Verdict.class);
        verify(executions).submit(submitted.capture(), eq(ExecutionSource.VERDICT), eq(LAST), any(SizingInfo.class));
        assertEquals(0, LAST.compareTo(submitted.getValue().entry()));
        assertEquals(0, new BigDecimal("116").compareTo(submitted.getValue().stop()));
        assertTrue(submitted.getValue().quantity().signum() > 0);
        verify(notifier, never()).send(any(), any());
    }

    private void verifyNoSubmit() {
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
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

    private void givenContext(String symbol, List<Position> positions) {
        Portfolio portfolio = new Portfolio(positions, TOTAL,
                Map.of(Ccy.USD, new BigDecimal("500"), Ccy.EUR, new BigDecimal("550")), Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        PriceSnapshot snapshot = new PriceSnapshot(symbol, LAST, LAST, Instant.now());
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext(symbol, "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    /** One share held, worth 60 000 KZT: far below every cap. */
    private static Position held(String symbol, Venue venue, Ccy ccy) {
        return new Position(symbol, null, venue, BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("110"), LAST, ccy,
                new BigDecimal("60000"), BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.now().minus(Duration.ofDays(5)));
    }

    private static TriggerSignal signal(String symbol) {
        return new TriggerSignal(symbol, TriggerType.NEWS, "news", Instant.now());
    }

    private static Verdict verdict(String symbol) {
        return new Verdict(symbol, Action.BUY, new BigDecimal("10"), LAST, null, null, 0.7, "test",
                Instant.now().plus(Duration.ofMinutes(15)));
    }

    /** Bars of close 120, high 121, low 119: every true range is 2, so ATR = 2. */
    private static List<DailyBar> flatBars(int count) {
        List<DailyBar> bars = new ArrayList<>();
        LocalDate day = LocalDate.of(2026, 10, 1);
        for (int i = 0; i < count; i++) {
            bars.add(new DailyBar(day.plusDays(i), LAST, new BigDecimal("121"), new BigDecimal("119"), LAST, 1000));
        }
        return bars;
    }
}
