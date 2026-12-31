package io.github.signalbot.execution;

import io.github.signalbot.domain.model.Action;

import java.math.BigDecimal;
import java.time.Duration;

/** Outbound channel that asks the operator to confirm an execution (Telegram buttons). */
public interface ExecutionGateway {

    void promptExecution(long executionId, String symbol, Action action, BigDecimal quantity, BigDecimal refPrice);

    /**
     * Asks again about a protective exit the operator has not confirmed (D-013). Without its own text a channel
     * repeats the prompt.
     *
     * @param lastPrice the current price, or {@code null} when it cannot be read
     * @param waiting   how long the exit has been waiting
     */
    default void remindExit(long executionId, String symbol, Action action, BigDecimal quantity, BigDecimal refPrice,
                            BigDecimal lastPrice, Duration waiting) {
        promptExecution(executionId, symbol, action, quantity, refPrice);
    }
}
