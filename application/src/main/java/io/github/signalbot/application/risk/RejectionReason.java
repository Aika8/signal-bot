package io.github.signalbot.application.risk;

/** Why a verdict was rejected by the hard risk limits. */
public enum RejectionReason {
    DAILY_LOSS_STOP,
    MAX_TRADES_PER_DAY,
    MIN_HOLDING_PERIOD,
    MAX_OPEN_POSITIONS,
    /**
     * Not produced since D-003 (concentration caps the size): the 30% concentration limit now lowers the quantity
     * instead of rejecting the verdict. Kept, not deleted, so old records and callers still compile (SB-958, #24).
     */
    @Deprecated
    SYMBOL_CONCENTRATION
}
