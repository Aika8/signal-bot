package io.github.signalbot.trigger;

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
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionEngine;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PriceHistory;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261204-2: a BUY rejected by its size (D-003) tells the operator the numbers behind the rejection. USD/KZT
 * 525, entry (last) 190 USD; the context carries a positive ATR, so no bars are fetched.
 */
class LiveDecisionSizeRejectionTextTest {

    private static final String SYMBOL = "AAPL";
    private static final BigDecimal LAST = new BigDecimal("190");

    private final DecisionEngine engine = mock(DecisionEngine.class);
    private final ContextAssembler assembler = mock(ContextAssembler.class);
    private final Notifier notifier = mock(Notifier.class);
    private final ExecutionService executions = mock(ExecutionService.class);
    private final PriceHistory history = mock(PriceHistory.class);
    private final TradeQueryStore tradeQuery = mock(TradeQueryStore.class);
    private final DailyPnlStore dailyPnl = mock(DailyPnlStore.class);
    private final FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("525"), new BigDecimal("550")));
    private final FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"),
            new BigDecimal("0.001"), new BigDecimal("0.005"), new BigDecimal("1"), new BigDecimal("0.10"), 0));
    private final TriggerSignal signal = new TriggerSignal(SYMBOL, TriggerType.NEWS, "news", Instant.now());

    LiveDecisionSizeRejectionTextTest() {
        when(dailyPnl.realizedOn(any(LocalDate.class))).thenReturn(BigDecimal.ZERO);
        when(tradeQuery.countBetween(any(), any())).thenReturn(0);
    }

    @Test
    void riskRejectionShowsTheBudgetAndTheRiskOfOneShare() {
        // Stop 140 is 2.5 ATR(20) below 190: Claude's stop is kept. 50 × 525 = 26 250 KZT > 1R 10 000 KZT.
        givenContext(new BigDecimal("1000000"), new BigDecimal("20"), List.of(), cash("1000000"));
        when(engine.decide(any())).thenReturn(buy("10", "140"));

        String text = rejectionText();

        assertTrue(text.contains("REJECTED: risk budget too small for this stop distance: 1R budget 10000 KZT "
                + "(1% of 1000000 KZT), one share risks 26250 KZT (entry 190 \u2212 stop 140, \u00d7 525)"), text);
    }

    @Test
    void cashRejectionShowsTheFreeCashAndThePriceOfOneShare() {
        // Total 100 000 000 KZT: the 1R budget buys 38 shares; 50 000 KZT does not buy one at 99 750 KZT.
        givenContext(new BigDecimal("100000000"), new BigDecimal("20"), List.of(), cash("50000"));
        when(engine.decide(any())).thenReturn(buy("10", "140"));

        String text = rejectionText();

        assertTrue(text.contains("REJECTED: available cash buys less than one share: free cash 50000 KZT, "
                + "one share costs 99750 KZT"), text);
    }

    @Test
    void concentrationRejectionShowsTheCapAndWhatIsHeld() {
        // Stop 175 is 2.5 ATR(6) below 190: 15 × 525 = 7 875 KZT a share, 1R 10 000 KZT → 1 share by risk.
        // 30 % of 1 000 000 = 300 000 KZT, 250 000 held → 50 000 KZT left < 99 750 KZT a share.
        Position held = new Position(SYMBOL, null, Venue.US, new BigDecimal("2"), new BigDecimal("2"),
                new BigDecimal("180"), LAST, Ccy.USD, new BigDecimal("250000"), BigDecimal.ZERO, BigDecimal.ZERO,
                false, false, Instant.now().minus(Duration.ofDays(5)));
        givenContext(new BigDecimal("1000000"), new BigDecimal("6"), List.of(held), cash("1000000"));
        when(engine.decide(any())).thenReturn(buy("10", "175"));

        String text = rejectionText();

        assertTrue(text.contains("REJECTED: concentration cap leaves less than one share: "
                + "cap 300000 KZT (30% of total), already held 250000 KZT"), text);
    }

    @Test
    void claudeRejectionShowsTheQuantityClaudeAskedFor() {
        givenContext(new BigDecimal("100000000"), new BigDecimal("20"), List.of(), cash("1000000"));
        when(engine.decide(any())).thenReturn(buy("0.5", "140"));

        String text = rejectionText();

        assertTrue(text.contains("REJECTED: Claude's quantity is below one share: Claude asked for 0.5 shares"),
                text);
    }

    private String rejectionText() {
        handler().handle(signal);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(notifier).send(any(), text.capture());
        verify(executions, never()).submit(any(), any(), any());
        verify(executions, never()).submit(any(), any(), any(), any());
        verifyNoInteractions(history);
        return text.getValue();
    }

    private LiveDecisionHandler handler() {
        @SuppressWarnings("unchecked")
        ObjectProvider<PriceHistory> histories = mock(ObjectProvider.class);
        when(histories.getIfAvailable()).thenReturn(history);
        @SuppressWarnings("unchecked")
        ObjectProvider<DecisionEngine> engines = mock(ObjectProvider.class);
        when(engines.getIfAvailable()).thenReturn(engine);
        @SuppressWarnings("unchecked")
        ObjectProvider<Notifier> notifiers = mock(ObjectProvider.class);
        when(notifiers.getIfAvailable()).thenReturn(notifier);
        return new LiveDecisionHandler(engines, assembler, new RiskLimitEvaluator(RiskLimits.defaults()), notifiers,
                tradeQuery, dailyPnl, fx, executions, histories, RiskLimits.defaults(), fees);
    }

    private void givenContext(BigDecimal total, BigDecimal atr, List<Position> positions, List<CashBalance> cash) {
        Portfolio portfolio = new Portfolio(positions, total, Map.of(Ccy.USD, new BigDecimal("525")), Instant.now());
        PriceSnapshot snapshot = new PriceSnapshot(SYMBOL, LAST, LAST, Instant.now());
        when(assembler.assemble(any(), any(), any())).thenReturn(
                new DecisionContext(SYMBOL, "news", portfolio, cash, List.of(), snapshot, null, true, atr));
    }

    private static List<CashBalance> cash(String kzt) {
        BigDecimal amount = new BigDecimal(kzt);
        return List.of(new CashBalance(Ccy.KZT, amount, amount, BigDecimal.ZERO));
    }

    private static Verdict buy(String quantity, String stop) {
        return new Verdict(SYMBOL, Action.BUY, new BigDecimal(quantity), LAST, new BigDecimal(stop), null, 0.7,
                "test", Instant.now().plus(Duration.ofMinutes(15)));
    }
}
