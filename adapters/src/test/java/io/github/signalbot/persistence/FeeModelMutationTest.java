package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.Venue;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Kills the mutants of {@link FeeModel} that {@link FeeModelTest}, {@link FeeModelEdgeTest} and
 * {@link FeeModelPropertyTest} let survive (SB-703, report in {@code docs/backlog/reports/SB-703.md}). Fee
 * parameters are the values of {@code application.yml} (0.005 USD/share, 1.00 USD/order, 0.1 % non-US); only the
 * USD/KZT rate varies.
 */
class FeeModelMutationTest {

    private static final BigDecimal NOT_USED = new BigDecimal("999999");

    private static FeeModel model(String usdKzt) {
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal(usdKzt), new BigDecimal("565")));
        PaperWalletProperties props = new PaperWalletProperties(
                new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        return new FeeModel(fx, props);
    }

    @Test
    void usTotalAddsTheRoundedPartsEvenWhenBothRoundDown() {
        // A rate with five decimals gives a per-order part that itself needs rounding (a rate with at most four
        // decimals never does, so rounding the sum and adding the rounded parts agree there).
        // rate 525.00004, 100 shares:
        //   per share 0.005 * 100 * 525.00004 = 262.50002 -> 262.5000
        //   per order 1.00 * 525.00004        = 525.00004 -> 525.0000
        //   total = 262.5000 + 525.0000 = 787.5000 (rounding the unrounded sum 787.50006 would give 787.5001)
        FeeBreakdown fee = model("525.00004").compute(Venue.US, new BigDecimal("100"), NOT_USED);
        assertEquals(new BigDecimal("262.5000"), fee.perShareKzt());
        assertEquals(new BigDecimal("525.0000"), fee.perOrderKzt());
        assertEquals(new BigDecimal("0.0000"), fee.percentageKzt());
        assertEquals(new BigDecimal("787.5000"), fee.totalKzt());
    }
}
