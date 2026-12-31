package io.github.signalbot.decision;

/** A separate Claude budget with its own cap (D-014). */
public enum ClaudeBucket {
    /** Verdicts and the nightly review: one budget per America/New_York calendar day. */
    SIGNALS,
    /** The weekly scan: one budget per scan. */
    SCAN
}
