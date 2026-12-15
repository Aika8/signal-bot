package io.github.signalbot.application.review;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Turns journal entries into the text of one Telegram message. Pure: no I/O, no clock.
 *
 * <p>Each entry is a block of lines, blocks separated by an empty line:
 * <pre>
 * 2026-12-01 AAPL · entry 190.50 · stop 185.00 (atr) · open
 * reason: breakout on earnings beat
 *
 * 2026-11-20 MSFT · entry 410.00 · stop 400.00 (claude)
 * exit 2026-11-27 at 422.50 (trail) · +1.25R
 * reason: not recorded
 * </pre>
 * <ul>
 *   <li>Prices are shown as stored ({@link BigDecimal#toPlainString()}), never rounded.</li>
 *   <li>R is rounded {@link RoundingMode#HALF_UP} to two decimals and always carries a sign: {@code +} for zero
 *       and above, the minus sign U+2212 ({@code −}) below zero, e.g. {@code +1.25R}, {@code −1.00R}.</li>
 *   <li>A closed trade without R reads {@code R: n/a (no 1R stored)}; a missing reason {@code reason: not
 *       recorded}; a missing stop {@code stop not recorded}; a missing stop source or exit kind is left out.</li>
 *   <li>A reason longer than {@link #MAX_REASON_CHARS} characters is cut and ends with {@code …}.</li>
 *   <li>The whole text is at most {@link #MAX_MESSAGE_CHARS} characters (one Telegram message): entries are taken
 *       in the given order while they fit, and the rest are counted in a last line
 *       {@code … N more not shown}.</li>
 * </ul>
 */
public final class JournalFormatter {

    /** Telegram's limit for one message. */
    public static final int MAX_MESSAGE_CHARS = 4096;

    /** Longest reason shown per entry, so that ten entries fit in one message. */
    public static final int MAX_REASON_CHARS = 250;

    static final String EMPTY = "No trades in the journal yet.";

    private static final String MINUS = "−";
    private static final String SEPARATOR = "\n\n";

    private JournalFormatter() {
    }

    /**
     * @param entries the trades to show, in display order (the caller picks which and how many), not null
     * @return the message text, never longer than {@link #MAX_MESSAGE_CHARS}
     */
    public static String format(List<JournalEntry> entries) {
        if (entries == null) {
            throw new IllegalArgumentException("entries are required");
        }
        if (entries.isEmpty()) {
            return EMPTY;
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            String block = (text.isEmpty() ? "" : SEPARATOR) + entry(entries.get(i));
            int leftAfter = entries.size() - i - 1;
            int reserve = leftAfter == 0 ? 0 : SEPARATOR.length() + omitted(entries.size()).length();
            if (text.length() + block.length() + reserve > MAX_MESSAGE_CHARS) {
                int omitted = entries.size() - i;
                text.append(text.isEmpty() ? "" : SEPARATOR).append(omitted(omitted));
                return text.toString();
            }
            text.append(block);
        }
        return text.toString();
    }

    /** The text block of one entry, without a trailing newline. */
    static String entry(JournalEntry e) {
        StringBuilder s = new StringBuilder();
        s.append(e.entered()).append(' ').append(e.symbol())
                .append(" · entry ").append(e.entryPrice().toPlainString());
        if (e.stop() == null) {
            s.append(" · stop not recorded");
        } else {
            s.append(" · stop ").append(e.stop().toPlainString());
            if (e.stopSource() != null && !e.stopSource().isBlank()) {
                s.append(" (").append(e.stopSource().strip()).append(')');
            }
        }
        if (e.isOpen()) {
            s.append(" · open");
        } else {
            s.append("\nexit ").append(e.exited()).append(" at ").append(e.exitPrice().toPlainString());
            if (e.exitKind() != null && !e.exitKind().isBlank()) {
                s.append(" (").append(e.exitKind().strip()).append(')');
            }
            s.append(" · ").append(e.resultR() == null ? "R: n/a (no 1R stored)" : r(e.resultR()));
        }
        s.append("\nreason: ").append(reason(e.reason()));
        return s.toString();
    }

    /** {@code +1.25R}, {@code −1.00R}, {@code +0.00R}. */
    static String r(BigDecimal resultR) {
        BigDecimal rounded = resultR.setScale(2, RoundingMode.HALF_UP);
        String sign = rounded.signum() < 0 ? MINUS : "+";
        return sign + rounded.abs().toPlainString() + "R";
    }

    private static String reason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "not recorded";
        }
        String oneLine = reason.strip().replaceAll("\\s+", " ");
        if (oneLine.length() <= MAX_REASON_CHARS) {
            return oneLine;
        }
        int cut = MAX_REASON_CHARS - 1;
        if (Character.isHighSurrogate(oneLine.charAt(cut - 1))) {
            cut--;
        }
        return oneLine.substring(0, cut) + "…";
    }

    private static String omitted(int count) {
        return "… " + count + " more not shown";
    }
}
