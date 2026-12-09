package io.github.signalbot.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link FxProperties} and {@link PaperWalletProperties} refuse values that would book wrong money, naming the
 * property, so a bad environment value stops the start-up (D-001, D-011).
 */
class MoneyPropertiesValidationTest {

    private static final BigDecimal SEED = new BigDecimal("1000000");
    private static final BigDecimal FEE_RATE = new BigDecimal("0.001");
    private static final BigDecimal PER_SHARE = new BigDecimal("0.005");
    private static final BigDecimal PER_ORDER = new BigDecimal("1.00");
    private static final BigDecimal TAX = new BigDecimal("0.10");

    private static void assertRefused(String property, Runnable construction) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, construction::run);
        assertTrue(e.getMessage().contains(property), "message should name " + property + ": " + e.getMessage());
    }

    private static BigDecimal bd(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    // --- FX ---

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "0.00"})
    void usdRateZeroOrNegativeIsRefused(String rate) {
        assertRefused("signalbot.fx.usd-kzt", () -> new FxProperties(bd(rate), bd("565")));
    }

    @Test
    void usdRateNullIsRefused() {
        assertRefused("signalbot.fx.usd-kzt", () -> new FxProperties(null, bd("565")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "0.00"})
    void eurRateZeroOrNegativeIsRefused(String rate) {
        assertRefused("signalbot.fx.eur-kzt", () -> new FxProperties(bd("525"), bd(rate)));
    }

    @Test
    void eurRateNullIsRefused() {
        assertRefused("signalbot.fx.eur-kzt", () -> new FxProperties(bd("525"), null));
    }

    @Test
    void applicationYmlAndTestRatesAreAccepted() {
        assertDoesNotThrow(() -> new FxProperties(bd("525.0"), bd("565.0")));
        assertDoesNotThrow(() -> new FxProperties(bd("500"), bd("550")));
        assertDoesNotThrow(() -> new FxProperties(bd("0.0001"), bd("0.0001")));
    }

    // --- paper wallet ---

    @Test
    void seedNullOrNegativeIsRefused() {
        assertRefused("signalbot.paper.seed-kzt",
                () -> new PaperWalletProperties(null, FEE_RATE, PER_SHARE, PER_ORDER, TAX, 60));
        assertRefused("signalbot.paper.seed-kzt",
                () -> new PaperWalletProperties(bd("-1"), FEE_RATE, PER_SHARE, PER_ORDER, TAX, 60));
    }

    @Test
    void feeRateNullOrNegativeIsRefused() {
        assertRefused("signalbot.paper.fee-rate",
                () -> new PaperWalletProperties(SEED, null, PER_SHARE, PER_ORDER, TAX, 60));
        assertRefused("signalbot.paper.fee-rate",
                () -> new PaperWalletProperties(SEED, bd("-0.001"), PER_SHARE, PER_ORDER, TAX, 60));
    }

    @Test
    void feePerShareNullOrNegativeIsRefused() {
        assertRefused("signalbot.paper.fee-per-share-usd",
                () -> new PaperWalletProperties(SEED, FEE_RATE, null, PER_ORDER, TAX, 60));
        assertRefused("signalbot.paper.fee-per-share-usd",
                () -> new PaperWalletProperties(SEED, FEE_RATE, bd("-0.005"), PER_ORDER, TAX, 60));
    }

    @Test
    void feePerOrderNullOrNegativeIsRefused() {
        assertRefused("signalbot.paper.fee-per-order-usd",
                () -> new PaperWalletProperties(SEED, FEE_RATE, PER_SHARE, null, TAX, 60));
        assertRefused("signalbot.paper.fee-per-order-usd",
                () -> new PaperWalletProperties(SEED, FEE_RATE, PER_SHARE, bd("-1"), TAX, 60));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "1", "1.00", "1.5"})
    void taxRateOutsideZeroToOneIsRefused(String rate) {
        assertRefused("signalbot.paper.tax-rate",
                () -> new PaperWalletProperties(SEED, FEE_RATE, PER_SHARE, PER_ORDER, bd(rate), 60));
    }

    @Test
    void taxRateNullIsRefused() {
        assertRefused("signalbot.paper.tax-rate",
                () -> new PaperWalletProperties(SEED, FEE_RATE, PER_SHARE, PER_ORDER, null, 60));
    }

    @Test
    void negativeFillDelayIsRefused() {
        assertRefused("signalbot.paper.fill-delay-seconds",
                () -> new PaperWalletProperties(SEED, FEE_RATE, PER_SHARE, PER_ORDER, TAX, -1));
    }

    @Test
    void applicationYmlAndTestValuesAreAccepted() {
        // application.yml
        assertDoesNotThrow(() -> new PaperWalletProperties(SEED, FEE_RATE, PER_SHARE, PER_ORDER, TAX, 60));
        // trigger tests: per-order fee 1, no fill delay
        assertDoesNotThrow(() -> new PaperWalletProperties(SEED, FEE_RATE, PER_SHARE, bd("1"), TAX, 0));
    }

    @Test
    void zeroIsAllowedForSeedFeesTaxAndDelay() {
        BigDecimal zero = BigDecimal.ZERO;
        assertDoesNotThrow(() -> new PaperWalletProperties(zero, zero, zero, zero, zero, 0));
    }
}
