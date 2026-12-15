package io.github.signalbot.application.review;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JournalFormatterTest {

    private static final LocalDate IN = LocalDate.of(2026, 12, 1);
    private static final LocalDate OUT = LocalDate.of(2026, 12, 5);

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static JournalEntry open(String reason) {
        return new JournalEntry(IN, "AAPL", bd("190.50"), bd("185.00"), "atr", reason, null, null, null, null);
    }

    private static JournalEntry closed(String exitKind, BigDecimal resultR) {
        return new JournalEntry(IN, "MSFT", bd("410.00"), bd("400.00"), "claude", "breakout",
                OUT, bd("422.50"), exitKind, resultR);
    }

    @Test
    void openTradeShowsDateSymbolEntryStopWithSourceReasonAndOpen() {
        String text = JournalFormatter.format(List.of(open("breakout on volume")));

        assertEquals("2026-12-01 AAPL · entry 190.50 · stop 185.00 (atr) · open\n"
                + "reason: breakout on volume", text);
    }

    @Test
    void closedTradeAddsExitDatePriceKindAndSignedR() {
        String text = JournalFormatter.format(List.of(closed("trail", bd("1.25"))));

        assertEquals("2026-12-01 MSFT · entry 410.00 · stop 400.00 (claude)\n"
                + "exit 2026-12-05 at 422.50 (trail) · +1.25R\n"
                + "reason: breakout", text);
        assertFalse(text.contains("open"));
    }

    @Test
    void lossUsesTheMinusSignAndTwoDecimals() {
        String text = JournalFormatter.format(List.of(closed("stop", bd("-1"))));

        assertTrue(text.contains("exit 2026-12-05 at 422.50 (stop) · −1.00R"), text);
    }

    @Test
    void rIsRoundedHalfUpToTwoDecimalsWithASign() {
        assertEquals("+1.25R", JournalFormatter.r(bd("1.2450")));
        assertEquals("+1.24R", JournalFormatter.r(bd("1.2449")));
        assertEquals("−1.30R", JournalFormatter.r(bd("-1.3000")));
        assertEquals("−0.01R", JournalFormatter.r(bd("-0.0050")));
        assertEquals("+0.00R", JournalFormatter.r(bd("-0.0049")));
        assertEquals("+0.00R", JournalFormatter.r(BigDecimal.ZERO));
        assertEquals("+2.50R", JournalFormatter.r(bd("2.5")));
    }

    @Test
    void tradeWithoutReasonSaysNotRecorded() {
        assertTrue(JournalFormatter.format(List.of(open(null))).endsWith("reason: not recorded"));
        assertTrue(JournalFormatter.format(List.of(open("   "))).endsWith("reason: not recorded"));
    }

    @Test
    void closedTradeWithoutRSaysNoOneRStored() {
        String text = JournalFormatter.format(List.of(closed("verdict", null)));

        assertTrue(text.contains("exit 2026-12-05 at 422.50 (verdict) · R: n/a (no 1R stored)"), text);
    }

    @Test
    void missingStopAndUnknownExitKindAreSaidOrLeftOut() {
        JournalEntry e = new JournalEntry(IN, "KO", bd("60"), null, null, "x", OUT, bd("58"), null, bd("-0.5"));

        assertEquals("2026-12-01 KO · entry 60 · stop not recorded\n"
                + "exit 2026-12-05 at 58 · −0.50R\n"
                + "reason: x", JournalFormatter.format(List.of(e)));
    }

    @Test
    void stopWithoutSourceShowsTheStopOnly() {
        JournalEntry e = new JournalEntry(IN, "KO", bd("60"), bd("57.1234"), null, "x", null, null, null, null);

        assertTrue(JournalFormatter.format(List.of(e)).startsWith("2026-12-01 KO · entry 60 · stop 57.1234 · open"));
    }

    @Test
    void entriesAreSeparatedByAnEmptyLineInTheGivenOrder() {
        String text = JournalFormatter.format(List.of(open("a"), closed("stop", bd("-1"))));

        String[] blocks = text.split("\n\n");
        assertEquals(2, blocks.length);
        assertTrue(blocks[0].startsWith("2026-12-01 AAPL"));
        assertTrue(blocks[1].startsWith("2026-12-01 MSFT"));
    }

    @Test
    void reasonIsKeptOnOneLineAndCutWhenLong() {
        assertTrue(JournalFormatter.format(List.of(open("line one\nline two"))).endsWith("reason: line one line two"));

        String text = JournalFormatter.format(List.of(open("x".repeat(1000))));
        String reason = text.substring(text.indexOf("reason: ") + "reason: ".length());
        assertEquals(JournalFormatter.MAX_REASON_CHARS, reason.length());
        assertTrue(reason.endsWith("…"));
    }

    private static JournalEntry longest(int i) {
        return new JournalEntry(IN, "LONGSYM" + i, bd("12345.678901"), bd("12000.123456"), "claude-stop",
                "y".repeat(5000), OUT, bd("12999.999999"), "verdict", null);
    }

    @Test
    void tenEntriesWithLongReasonsFitInOneMessage() {
        List<JournalEntry> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add(longest(i));
        }

        String text = JournalFormatter.format(ten);

        assertTrue(text.length() <= JournalFormatter.MAX_MESSAGE_CHARS, "length " + text.length());
        assertEquals(10, text.split("\n\n").length);
        assertFalse(text.contains("more not shown"));
    }

    @Test
    void entriesThatDoNotFitAreCutAndCounted() {
        List<JournalEntry> twelve = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            twelve.add(longest(i));
        }

        String text = JournalFormatter.format(twelve);

        assertTrue(text.length() <= JournalFormatter.MAX_MESSAGE_CHARS, "length " + text.length());
        String[] blocks = text.split("\n\n");
        int shown = blocks.length - 1;
        assertTrue(shown >= 10 && shown < 12, "shown " + shown);
        assertEquals("… " + (12 - shown) + " more not shown", blocks[blocks.length - 1]);
        for (int i = 0; i < shown; i++) {
            assertTrue(blocks[i].startsWith("2026-12-01 LONGSYM" + i + " "), blocks[i]);
        }
    }

    @Test
    void tenShortEntriesAreAllShownWithoutACountLine() {
        List<JournalEntry> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add(open("short"));
        }

        String text = JournalFormatter.format(ten);

        assertEquals(10, text.split("\n\n").length);
        assertFalse(text.contains("more not shown"));
    }

    @Test
    void manyEntriesNeverExceedOneMessage() {
        List<JournalEntry> many = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            many.add(closed("stop", bd("-1")));
        }

        String text = JournalFormatter.format(many);

        assertTrue(text.length() <= JournalFormatter.MAX_MESSAGE_CHARS, "length " + text.length());
        assertTrue(text.matches("(?s).*\n\n… \\d+ more not shown"), text.substring(text.length() - 40));
    }

    @Test
    void roomIsKeptForTheCountLineWhenShownEntriesNearlyFillTheMessage() {
        // Sweeping the reason length makes the shown blocks end at every distance from the limit, including the
        // cases where they would fit on their own but leave no room for the "… N more not shown" line.
        for (int reasonLength = 1; reasonLength <= JournalFormatter.MAX_REASON_CHARS; reasonLength++) {
            List<JournalEntry> many = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                many.add(open("r".repeat(reasonLength)));
            }

            String text = JournalFormatter.format(many);

            assertTrue(text.length() <= JournalFormatter.MAX_MESSAGE_CHARS,
                    "reason length " + reasonLength + ": message length " + text.length());
            int shown = text.split("\n\n").length - 1;
            assertTrue(text.endsWith("\n\n… " + (100 - shown) + " more not shown"),
                    "reason length " + reasonLength + ": " + text.substring(text.length() - 40));
        }
    }

    @Test
    void emptyJournalSaysSo() {
        assertEquals("No trades in the journal yet.", JournalFormatter.format(List.of()));
    }

    @Test
    void inconsistentEntriesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntry(IN, "A", bd("1"), null, null, null, null, bd("2"), null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntry(IN, "A", bd("1"), null, null, null, null, null, null, bd("1")));
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntry(IN, "A", bd("1"), null, null, null, OUT, null, "stop", null));
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntry(null, "A", bd("1"), null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntry(IN, " ", bd("1"), null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new JournalEntry(IN, "A", null, null, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> JournalFormatter.format(null));
    }
}
