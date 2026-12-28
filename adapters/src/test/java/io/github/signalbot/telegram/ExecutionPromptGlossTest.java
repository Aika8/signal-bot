package io.github.signalbot.telegram;

import io.github.signalbot.application.risk.StopSource;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.execution.SizingInfo;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** AUTO-20261201-19: a BUY with sizing says the price currency and what 1R means, right before Skipped. */
class ExecutionPromptGlossTest {

    private static final String GLOSS = "Prices in USD. 1R = what you lose if the stop is hit (fees not included)";
    private static final String SKIP = "Skipped = do not take the trade";

    private static SizingInfo sizing() {
        return new SizingInfo(StopSource.ATR, new BigDecimal("185.00"), new BigDecimal("3.70"),
                new BigDecimal("7.6"), new BigDecimal("12500"), new BigDecimal("10"));
    }

    @Test
    void buyWithSizingHasTheGlossRightBeforeTheSkipLine() {
        String text = ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"),
                new BigDecimal("190.00"), new BigDecimal("182.40"), sizing());

        String[] lines = text.split("\n");
        assertEquals(SKIP, lines[lines.length - 1], text);
        assertEquals(GLOSS, lines[lines.length - 2], text);
        assertEquals(1, text.split(java.util.regex.Pattern.quote(GLOSS), -1).length - 1, text);
    }

    @Test
    void buyWithSizingButNoRiskOrAtrStillHasTheGloss() {
        SizingInfo bare = new SizingInfo(StopSource.CLAUDE, null, null, null, null, null);

        String text = ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"),
                new BigDecimal("190.00"), new BigDecimal("182.40"), bare);

        assertEquals("BUY AAPL x7 (ref 190.00) — confirm?\nStop 182.40 (CLAUDE)\n" + GLOSS + "\n" + SKIP, text);
    }

    @Test
    void buyWithKeptStopHasTheGlossAfterOneR() {
        String text = ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"),
                new BigDecimal("190.00"), new BigDecimal("182.40"), sizing(), null, new BigDecimal("185"));

        assertEquals("""
                BUY AAPL x7 (ref 190.00) — confirm?
                Stop 182.40 (ATR; Claude: 185.00)
                Kept stop 185.00 (held position; new stop 182.40)
                ATR(14) 3.70
                1R = 12 500 ₸ (qty 7)
                Prices in USD. 1R = what you lose if the stop is hit (fees not included)
                Skipped = do not take the trade""", text);
    }

    @Test
    void sellWithSizingIsUnchanged() {
        String text = ExecutionPromptFormatter.format("AAPL", Action.SELL, new BigDecimal("7"),
                new BigDecimal("190.00"), new BigDecimal("182.40"), sizing());

        assertEquals("SELL AAPL x7 (ref 190.00) — confirm?", text);
    }

    @Test
    void sellWithSuggestedLimitIsUnchanged() {
        String text = ExecutionPromptFormatter.format("AAPL", Action.SELL, new BigDecimal("7"),
                new BigDecimal("110.00"), null, null, new BigDecimal("109.8"));

        assertEquals("SELL AAPL x7 (ref 110.00) — confirm?\nSuggested limit 109.80", text);
    }

    @Test
    void buyWithoutSizingIsUnchanged() {
        String text = ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"),
                new BigDecimal("190.00"), new BigDecimal("182.40"), null);

        assertEquals("BUY AAPL x7 (ref 190.00) — confirm?", text);
        assertFalse(text.contains("USD"), text);
    }

    @Test
    void buyWithoutSizingButKeptStopIsUnchanged() {
        String text = ExecutionPromptFormatter.format("AAPL", Action.BUY, new BigDecimal("7"),
                new BigDecimal("190.00"), new BigDecimal("182.40"), null, null, new BigDecimal("185"));

        assertEquals("BUY AAPL x7 (ref 190.00) — confirm?\nKept stop 185.00 (held position; new stop 182.40)", text);
    }
}
