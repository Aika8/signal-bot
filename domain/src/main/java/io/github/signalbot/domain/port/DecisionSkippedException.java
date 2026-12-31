package io.github.signalbot.domain.port;

/**
 * The engine was not asked on purpose (its spending cap is reached, D-014) and the operator has been told once.
 * Unlike a plain {@link DecisionFailedException} it needs no alert of its own per trigger.
 */
public class DecisionSkippedException extends DecisionFailedException {

    public DecisionSkippedException(String message, Throwable cause) {
        super(message, cause);
    }
}
