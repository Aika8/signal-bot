package io.github.signalbot.application.scan;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** D-017: Finnhub's industry labels and the 11 sectors. */
class SectorTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Semiconductors|TECHNOLOGY",
            "Communications|TECHNOLOGY",
            "Media|COMMUNICATION_SERVICES",
            "Retail|CONSUMER_DISCRETIONARY",
            "Hotels, Restaurants & Leisure|CONSUMER_DISCRETIONARY",
            "Consumer products|CONSUMER_STAPLES",
            "Pharmaceuticals|HEALTH_CARE",
            "Banking|FINANCIALS",
            "Aerospace & Defense|INDUSTRIALS",
            "Energy|ENERGY",
            "Metals & Mining|MATERIALS",
            "Real Estate|REAL_ESTATE",
            "Utilities|UTILITIES",
            " health CARE |HEALTH_CARE"})
    void aKnownLabelHasASector(String label, Sector expected) {
        assertEquals(Optional.of(expected), Sector.ofIndustry(label));
    }

    @Test
    void anUnknownLabelIsNotGuessed() {
        assertEquals(Optional.empty(), Sector.ofIndustry("Space Tourism"));
        assertEquals(Optional.empty(), Sector.ofIndustry("N/A"));
        assertEquals(Optional.empty(), Sector.ofIndustry(""));
        assertEquals(Optional.empty(), Sector.ofIndustry(null));
    }

    @Test
    void thereAreElevenSectors() {
        assertEquals(11, Sector.values().length);
    }
}
