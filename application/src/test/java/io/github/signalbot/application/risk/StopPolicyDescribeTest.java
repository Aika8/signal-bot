package io.github.signalbot.application.risk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SB-956: {@link StopPolicy#describe()} states the band built from the same constants the rule uses. */
class StopPolicyDescribeTest {

    @Test
    void describesTheBandWithTheStartingValues() {
        assertEquals("For a BUY the stop must be 1.5-3 ATR below entry; otherwise code replaces it with entry - 2 ATR.",
                StopPolicy.describe());
    }

    @Test
    void readsTheNumbersFromTheConstants() {
        String text = StopPolicy.describe();
        assertTrue(text.contains(StopPolicy.MIN_ATR.toPlainString() + "-" + StopPolicy.MAX_ATR.toPlainString()
                + " ATR below entry"), text);
        assertTrue(text.endsWith("entry - " + StopPolicy.K.toPlainString() + " ATR."), text);
    }
}
