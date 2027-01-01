package io.github.signalbot.application.scan;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** D-017: rows of the file of 2026-12-29 whose name says "When-Issued"; only a symbol of that form is one. */
class WhenIssuedSymbolTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "CEG|Constellation Energy Corporation - Common Stock When-Issued|COMMON_STOCK",
            "SNDK|Sandisk Corporation - Common Stock When-Issued|COMMON_STOCK",
            "KBR.V|KBR, Inc. Common Stock When-Issued|WHEN_ISSUED",
            "FLEXV|Flex Ltd. - Ordinary Shares When-Issued|WHEN_ISSUED"})
    void theSymbolDecides(String symbol, String name, ListingClass expected) {
        assertEquals(expected, ListingClassifier.classify(new ListedSecurity(symbol, name, false, false, "N")));
    }
}
