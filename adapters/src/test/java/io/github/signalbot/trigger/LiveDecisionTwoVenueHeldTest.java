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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261218-25: with a symbol held on two venues, the live path uses the US/USD row whatever the order of the
 * portfolio rows. AAPL is held as KASE_GLOBAL/KZT x3 and as US/USD x5 (avg entry 100, market price 120); a SELL x5
 * is submitted x5 in both orders, neither rejected for the KASE row's venue nor floored to its three shares.
 */
class LiveDecisionTwoVenueHeldTest {

    private static final BigDecimal LAST = new BigDecimal("120");
    private static final BigDecimal FIVE = new BigDecimal("5");
    private static final BigDecimal THREE = new BigDecimal("3");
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

    LiveDecisionTwoVenueHeldTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
    }

    @Test
    void sellUsesTheUsRowWhenTheKaseRowComesFirst() {
        givenContext(held(Venue.KASE_GLOBAL, Ccy.KZT, THREE), held(Venue.US, Ccy.USD, FIVE));
        when(engine.decide(any())).thenReturn(sellFive());

        handler().handle(signal());

        assertSubmittedFive();
    }

    @Test
    void sellUsesTheUsRowWhenTheUsRowComesFirst() {
        givenContext(held(Venue.US, Ccy.USD, FIVE), held(Venue.KASE_GLOBAL, Ccy.KZT, THREE));
        when(engine.decide(any())).thenReturn(sellFive());

        handler().handle(signal());

        assertSubmittedFive();
    }

    private void assertSubmittedFive() {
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

    private void givenContext(Position first, Position second) {
        Portfolio portfolio = new Portfolio(List.of(first, second), new BigDecimal("10000000"),
                Map.of(Ccy.USD, new BigDecimal("500"), Ccy.EUR, new BigDecimal("550")), Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, new BigDecimal("5000000"),
                new BigDecimal("5000000"), BigDecimal.ZERO));
        PriceSnapshot snapshot = new PriceSnapshot("AAPL", LAST, LAST, Instant.now());
        when(assembler.assemble(any(), any(), any()))
                .thenReturn(new DecisionContext("AAPL", "news", portfolio, cash, List.of(), snapshot, null, true));
    }

    /** AAPL at avg entry 100, held for five days. */
    private static Position held(Venue venue, Ccy ccy, BigDecimal quantity) {
        return new Position("AAPL", null, venue, quantity, quantity, new BigDecimal("100"), LAST, ccy,
                new BigDecimal("300000"), BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.now().minus(Duration.ofDays(5)));
    }

    private static TriggerSignal signal() {
        return new TriggerSignal("AAPL", TriggerType.NEWS, "news", Instant.now());
    }

    private static Verdict sellFive() {
        return new Verdict("AAPL", Action.SELL, FIVE, LAST, null, null, 0.7, "test",
                Instant.now().plus(Duration.ofMinutes(15)));
    }
}
