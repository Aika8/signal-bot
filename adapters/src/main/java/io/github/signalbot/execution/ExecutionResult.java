package io.github.signalbot.execution;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.PaperFill;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * What actually happened to an execution after a fill/skip request. Callers
 * (Telegram, the sweeper) report this instead of assuming success.
 *
 * @param state the execution's state after the request, or null if not found
 * @param note  an operator-facing sentence appended to the SKIPPED message (AUTO-20261214-1), or null
 * @param paperFill     what the paper wallet booked for a FILLED result (AUTO-20261204-1), or null
 * @param askedQuantity the quantity the execution asked for, or null; shown when the booked quantity differs
 */
public record ExecutionResult(long executionId, Outcome outcome, ExecutionState state,
                              BigDecimal fillPrice, String detail, String note,
                              PaperFill paperFill, BigDecimal askedQuantity) {

    /** A result without a note, as before AUTO-20261214-1. */
    public ExecutionResult(long executionId, Outcome outcome, ExecutionState state, BigDecimal fillPrice,
                           String detail) {
        this(executionId, outcome, state, fillPrice, detail, null, null, null);
    }

    /** A result without a booked paper fill, as before AUTO-20261204-1. */
    public ExecutionResult(long executionId, Outcome outcome, ExecutionState state, BigDecimal fillPrice,
                           String detail, String note) {
        this(executionId, outcome, state, fillPrice, detail, note, null, null);
    }

    public enum Outcome {
        /** This request moved the execution PENDING -> FILLED and booked one paper trade. */
        FILLED,
        /** This request moved the execution PENDING -> SKIPPED. */
        SKIPPED,
        /** The execution was already resolved (by another reply, the sweeper or a timeout); nothing changed. */
        NOT_PENDING,
        NOT_FOUND,
        /** "ok" fill but no last price is available; the execution is still PENDING. */
        NO_PRICE,
        /**
         * The paper wallet rejected the fill and is unchanged; the execution is now FAILED, except a protective exit
         * of shares still held, which stays PENDING (D-013, see {@link #exitKept()}).
         */
        FAILED
    }

    /** Whether a failed fill left a protective exit PENDING because its shares are still held (D-013). */
    public boolean exitKept() {
        return outcome == Outcome.FAILED && state == ExecutionState.PENDING;
    }

    /** Operator-facing text for Telegram. */
    public String message() {
        return switch (outcome) {
            case FILLED -> "Filled at " + fillPrice + ".";
            case SKIPPED -> note == null || note.isBlank() ? "Skipped." : "Skipped. " + note;
            case NOT_PENDING -> "Execution " + executionId + " is already " + state + "; nothing changed.";
            case NOT_FOUND -> "Execution " + executionId + " not found.";
            case NO_PRICE -> "No last price available; not filled. Reply with a price.";
            case FAILED -> exitKept()
                    ? "Fill failed: " + detail + ". The shares are still held, so exit " + executionId
                            + " stays open: press Executed again."
                    : "Fill failed: " + detail + ". Execution " + executionId
                            + " marked FAILED; paper wallet unchanged.";
        };
    }

    /**
     * {@link #message()}, and for a FILLED result with a booked {@link PaperFill} the lines saying what the paper
     * wallet booked: side, symbol, quantity (and the asked quantity when it differs), fee and, for a SELL, the
     * realized gain and the accrued tax (AUTO-20261204-1).
     */
    public String operatorMessage() {
        if (outcome != Outcome.FILLED || paperFill == null) {
            return message();
        }
        BigDecimal booked = paperFill.quantity();
        StringBuilder text = new StringBuilder(message())
                .append("\nBooked: ").append(paperFill.action()).append(' ').append(paperFill.symbol())
                .append(" x").append(plainQuantity(booked));
        if (askedQuantity != null && booked != null && askedQuantity.compareTo(booked) != 0) {
            text.append(" (asked ").append(plainQuantity(askedQuantity)).append(')');
        }
        text.append(", fee ").append(kzt(paperFill.feeBreakdown().totalKzt())).append(" KZT.");
        if (paperFill.action() == Action.SELL) {
            text.append("\nRealized ").append(kzt(paperFill.realizedGain())).append(" KZT before fees; ");
            BigDecimal tax = paperFill.tax();
            if (tax != null && tax.signum() > 0) {
                text.append("tax ").append(kzt(tax)).append(" KZT accrued, not taken from cash.");
            } else {
                text.append("no tax.");
            }
        }
        return text.toString();
    }

    private static String plainQuantity(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString();
    }

    private static String kzt(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
