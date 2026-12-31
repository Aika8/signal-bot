package io.github.signalbot.decision;

/**
 * The call was not made because its worst case does not fit the Claude budget (D-014). Never retried and never
 * counted by the circuit breaker ({@code application.yml}).
 */
public class ClaudeBudgetExceededException extends RuntimeException {

    private final boolean closed;

    /** @param closed see {@link #closed()} */
    public ClaudeBudgetExceededException(String message, boolean closed) {
        super(message);
        this.closed = closed;
    }

    /**
     * True when the budget is used up and stays closed until its next key (the operator is told once). False when
     * only the reservations of calls still in flight are in the way: this call is lost, a later one may fit.
     */
    public boolean closed() {
        return closed;
    }
}
