package io.github.signalbot.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.DecisionFailedException;
import io.github.signalbot.domain.port.DecisionSkippedException;
import io.github.signalbot.persistence.DecisionStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** D-014: what the engine tells the budget about the symbol, and what a refusal becomes. */
class ClaudeDecisionEngineBudgetTest {

    private final ClaudeClient claude = mock(ClaudeClient.class);
    private final DecisionStore store = mock(DecisionStore.class);
    private final ClaudeDecisionEngine engine = new ClaudeDecisionEngine(claude, new ClaudePromptBuilder(),
            new ClaudeVerdictParser(), store, new ObjectMapper(), Clock.systemUTC());

    private static DecisionContext context(Portfolio portfolio) {
        return new DecisionContext("AAPL", "news", portfolio, List.of(), List.of(), null, null, true);
    }

    @ParameterizedTest
    @CsvSource({"AAPL, 5, true", "AAPL, 0, false", "MSFT, 5, false"})
    void onlyAPositionWithSharesIsHeld(String heldSymbol, BigDecimal quantity, boolean held) {
        when(claude.complete(any(ClaudeRequest.class)))
                .thenReturn("{\"action\":\"HOLD\",\"quantity\":0,\"confidence\":0.3}");
        Position position = new Position(heldSymbol, null, Venue.US, quantity, quantity, BigDecimal.TEN,
                BigDecimal.TEN, Ccy.USD, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.EPOCH);

        engine.decide(context(new Portfolio(List.of(position), BigDecimal.TEN, Map.of(), Instant.EPOCH)));

        ArgumentCaptor<ClaudeRequest> request = ArgumentCaptor.forClass(ClaudeRequest.class);
        verify(claude).complete(request.capture());
        assertEquals(held, request.getValue().held());
        assertEquals("AAPL", request.getValue().symbol());
    }

    @Test
    void anUnknownPortfolioMeansNotHeld() {
        assertFalse(ClaudeRequest.verdict(context(null), "", "").held());
    }

    @Test
    void aClosedBudgetIsASkipAndIsNotStoredAsADecision() {
        when(claude.complete(any(ClaudeRequest.class))).thenThrow(new ClaudeBudgetExceededException("spent", true));
        assertThrows(DecisionSkippedException.class, () -> engine.decide(context(null)));
        verifyNoInteractions(store);
    }

    @Test
    void aCallThatOnlyMetOthersInFlightIsAnOrdinaryFailureTheOperatorSees() {
        when(claude.complete(any(ClaudeRequest.class))).thenThrow(new ClaudeBudgetExceededException("busy", false));
        DecisionFailedException e = assertThrows(DecisionFailedException.class, () -> engine.decide(context(null)));
        assertFalse(e instanceof DecisionSkippedException);
    }
}
