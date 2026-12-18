package io.github.signalbot.decision;

import io.github.signalbot.application.risk.StopPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SB-956: the system prompt's stop band is the one {@link StopPolicy} describes, stated exactly once. */
class ClaudePromptStopBandTest {

    private final String system = new ClaudePromptBuilder().systemPrompt();

    @Test
    void systemPromptCarriesStopPolicyBandAsARuleLine() {
        assertTrue(system.contains("\n- " + StopPolicy.describe() + "\n"), system);
    }

    @Test
    void bandIsStatedOnce() {
        String band = StopPolicy.describe();
        assertEquals(system.indexOf(band), system.lastIndexOf(band));
    }

    @Test
    void noFormatPlaceholderLeftOver() {
        assertTrue(!system.contains("%s"), system);
    }
}
