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
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261212-5: two verdicts handled on two threads at the same time see each other's PENDING execution, so they
 * cannot both pass the daily trade limit. One trade is already booked today (limit 2, {@link RiskLimits#defaults()});
 * the AAPL handling is held inside its earnings calendar call while MSFT is handled.
 */
class LiveDecisionConcurrentVerdictsTest {

    private static final BigDecimal LAST = new BigDecimal("100");
    private static final BigDecimal TOTAL = new BigDecimal("10000000");
    private static final BigDecimal CASH = new BigDecimal("5000000");

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    private final PriceHistory history = mock(PriceHistory.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final EarningsCalendar calendar = mock(EarningsCalendar.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));

    private final List<ExecutionRow> pendingRows = new CopyOnWriteArrayList<>();
    private final AtomicInteger submits = new AtomicInteger();
    private final ExecutionService executions = mock(ExecutionService.class, invocation -> {
        String name = invocation.getMethod().getName();
        if ("pending".equals(name)) {
            return List.copyOf(pendingRows);
        }
        if ("submit".equals(name)) {
            Verdict v = invocation.getArgument(0);
            long id = submits.incrementAndGet();
            pendingRows.add(new ExecutionRow(id, v.symbol(), v.action(), ExecutionSource.VERDICT, v.quantity(),
                    v.stop(), null, LAST, ExecutionState.PENDING, Instant.now()));
            return id;
        }
        return RETURNS_DEFAULTS.answer(invocation);
    });

    private final CountDownLatch aaplInCalendar = new CountDownLatch(1);
    private final CountDownLatch releaseAapl = new CountDownLatch(1);

    LiveDecisionConcurrentVerdictsTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(1);
        when(history.dailyBars(anyString(), eq(LiveDecisionHandler.ATR_BARS))).thenReturn(flatBars(30));
        when(assembler.assemble(any(), any(), any())).thenAnswer(inv -> context(inv.getArgument(0)));
        when(engine.decide(any())).thenAnswer(inv -> buy(((DecisionContext) inv.getArgument(0)).symbol()));
        when(calendar.upcoming(anyString(), any(), any())).thenAnswer(inv -> {
            if ("AAPL".equals(inv.getArgument(0))) {
                aaplInCalendar.countDown();
                assertTrue(releaseAapl.await(10, TimeUnit.SECONDS), "AAPL never released");
            }
            return List.of();
        });
    }

    @Test
    void secondConcurrentBuyIsRejectedByTheDailyTradeLimit() throws InterruptedException {
        LiveDecisionHandler handler = handler();
        Thread aapl = new Thread(() -> handler.handle(signal("AAPL")), "aapl-verdict");
        Thread msft = new Thread(() -> handler.handle(signal("MSFT")), "msft-verdict");

        aapl.start();
        assertTrue(aaplInCalendar.await(10, TimeUnit.SECONDS), "AAPL never reached its earnings calendar call");
        msft.start();
        msft.join(500);
        releaseAapl.countDown();
        aapl.join(10_000);
        msft.join(10_000);

        assertFalse(aapl.isAlive(), "AAPL handling did not finish");
        assertFalse(msft.isAlive(), "MSFT handling did not finish");
        assertEquals(1, submits.get(), "exactly one of the two BUYs may be submitted");
        verify(notifier).send(argThat(v -> v.action() == Action.BUY), contains("Max 2 executed trades"));
    }

    @Test
    void aSingleVerdictIsStillSubmitted() {
        releaseAapl.countDown();

        handler().handle(signal("AAPL"));

        assertEquals(1, submits.get());
        assertEquals("AAPL", pendingRows.get(0).symbol());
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
                new RiskProperties(2), calendars, Clock.systemUTC());
    }

    private static TriggerSignal signal(String symbol) {
        return new TriggerSignal(symbol, TriggerType.NEWS, "news", Instant.now());
    }

    private static Verdict buy(String symbol) {
        return new Verdict(symbol, Action.BUY, new BigDecimal("10"), new BigDecimal("101"), null, null, 0.7, "test",
                Instant.now().plus(Duration.ofMinutes(15)));
    }

    private static DecisionContext context(String symbol) {
        Portfolio portfolio = new Portfolio(List.of(), TOTAL, Map.of(Ccy.USD, new BigDecimal("500")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(symbol, LAST, LAST, Instant.now());
        List<CashBalance> cash = List.of(new CashBalance(Ccy.KZT, CASH, CASH, BigDecimal.ZERO));
        return new DecisionContext(symbol, "news", portfolio, cash, List.of(), snapshot, null, true);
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
