package io.github.signalbot.application.scan;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** D-017: thresholds that make no sense are refused. */
class ScanLimitsTest {

    private static ScanLimits limits(String turnover, String price, String min, String max, int perSector) {
        return new ScanLimits(number(turnover), number(price), number(min), number(max), perSector);
    }

    private static BigDecimal number(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    @Test
    void refusesMissingNonPositiveAndCrossedLimits() {
        assertDoesNotThrow(() -> limits("1", "1", "2", "2", 1));
        assertThrows(IllegalArgumentException.class, () -> limits("0", "10", "2", "4", 3));
        assertThrows(IllegalArgumentException.class, () -> limits(null, "10", "2", "4", 3));
        assertThrows(IllegalArgumentException.class, () -> limits("1", "-10", "2", "4", 3));
        assertThrows(IllegalArgumentException.class, () -> limits("1", "10", "0", "4", 3));
        assertThrows(IllegalArgumentException.class, () -> limits("1", "10", "4.1", "4", 3));
        assertThrows(IllegalArgumentException.class, () -> limits("1", "10", "2", "4", 0));
    }
}
