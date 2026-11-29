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
 * Edges of {@link FeeModel} not covered by {@link FeeModelTest}. Fee parameters are the values of
 * {@code application.yml} (0.005 USD/share, 1.00 USD/order, 0.1 % non-US); only the FX rate varies where a
 * rounding edge needs it. Every amount is compared with {@code assertEquals} on the exact {@link BigDecimal},
 * so the scale (4) is pinned too.
 */
class FeeModelEdgeTest {

    private static final BigDecimal NOT_USED = new BigDecimal("999999");

    private static FeeModel model(String usdKzt) {
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal(usdKzt), new BigDecimal("565")));
        PaperWalletProperties props = new PaperWalletProperties(
                new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        return new FeeModel(fx, props);
    }

    @Test
    void oneShareOnUsGivesAFractionalPerShareFeeAtScaleFour() {
        // per share: 0.005 * 1 * 525 = 2.625 -> 2.6250 ; per order: 1.00 * 525 = 525.00 -> 525.0000
        // total: 2.6250 + 525.0000 = 527.6250
        FeeBreakdown fee = model("525").compute(Venue.US, BigDecimal.ONE, NOT_USED);
        assertEquals(new BigDecimal("2.6250"), fee.perShareKzt());
        assertEquals(new BigDecimal("525.0000"), fee.perOrderKzt());
        assertEquals(new BigDecimal("0.0000"), fee.percentageKzt());
        assertEquals(new BigDecimal("527.6250"), fee.totalKzt());
    }

    @Test
    void perOrderFeeIsAFlatAdditionNotAMinimum() {
        // The model has no per-order minimum: the per-order fee is added on top of the per-share part.
        // zero shares: per share 0.005 * 0 * 525 = 0.0000 ; total = 525.0000 (the flat part alone)
        FeeBreakdown none = model("525").compute(Venue.US, BigDecimal.ZERO, NOT_USED);
        assertEquals(new BigDecimal("0.0000"), none.perShareKzt());
        assertEquals(new BigDecimal("525.0000"), none.totalKzt());
        // 1000 shares: per share 0.005 * 1000 * 525 = 2625.0000 ; total = 2625 + 525 = 3150.0000
        // (a minimum of 1 USD would give 2625.0000 here; the flat fee gives 3150.0000)
        FeeBreakdown many = model("525").compute(Venue.US, new BigDecimal("1000"), NOT_USED);
        assertEquals(new BigDecimal("2625.0000"), many.perShareKzt());
        assertEquals(new BigDecimal("525.0000"), many.perOrderKzt());
        assertEquals(new BigDecimal("3150.0000"), many.totalKzt());
    }

    @Test
    void fractionalQuantityIsChargedPerFractionOfAShare() {
        // 0.005 * 1.5 * 525 = 3.9375 (exact at scale 4) ; total = 3.9375 + 525 = 528.9375
        FeeBreakdown fee = model("525").compute(Venue.US, new BigDecimal("1.5"), NOT_USED);
        assertEquals(new BigDecimal("3.9375"), fee.perShareKzt());
        assertEquals(new BigDecimal("528.9375"), fee.totalKzt());
    }

    @Test
    void kztConversionRoundsHalfUpToFourDecimals() {
        // rate 525.01: per share 0.005 * 1 * 525.01 = 2.62505 -> HALF_UP 2.6251 (HALF_EVEN would give 2.6250)
        // per order 1.00 * 525.01 = 525.0100 ; total = 2.6251 + 525.0100 = 527.6351
        FeeBreakdown fee = model("525.01").compute(Venue.US, BigDecimal.ONE, NOT_USED);
        assertEquals(new BigDecimal("2.6251"), fee.perShareKzt());
        assertEquals(new BigDecimal("525.0100"), fee.perOrderKzt());
        assertEquals(new BigDecimal("527.6351"), fee.totalKzt());
    }

    @Test
    void totalIsTheSumOfTheRoundedParts() {
        // rate 525.0011: per share 0.005 * 1 * 525.0011 = 2.6250055 -> 2.6250 (6th decimal does not carry)
        // per order 1.00 * 525.0011 = 525.0011 ; total = 2.6250 + 525.0011 = 527.6261
        // (rounding the unrounded sum 527.6261055 gives the same here; the parts are what is stored)
        FeeBreakdown fee = model("525.0011").compute(Venue.US, BigDecimal.ONE, NOT_USED);
        assertEquals(new BigDecimal("2.6250"), fee.perShareKzt());
        assertEquals(new BigDecimal("525.0011"), fee.perOrderKzt());
        assertEquals(new BigDecimal("527.6261"), fee.totalKzt());
    }

    @Test
    void nonUsVenueChargesExactlyZeroPointOnePercent() {
        // KASE_GLOBAL is non-US too: 0.001 * 250000 = 250.0000 ; quantity plays no part
        FeeBreakdown fee = model("525").compute(Venue.KASE_GLOBAL, new BigDecimal("7"), new BigDecimal("250000"));
        assertEquals(new BigDecimal("250.0000"), fee.percentageKzt());
        assertEquals(new BigDecimal("0.0000"), fee.perShareKzt());
        assertEquals(new BigDecimal("0.0000"), fee.perOrderKzt());
        assertEquals(new BigDecimal("250.0000"), fee.totalKzt());
        assertEquals("percentage", fee.model());
    }

    @Test
    void nonUsPercentageRoundsHalfUpToFourDecimals() {
        // 0.001 * 100000.05 = 100.00005 -> HALF_UP 100.0001 (HALF_EVEN would give 100.0000)
        FeeBreakdown up = model("525").compute(Venue.KASE, BigDecimal.ONE, new BigDecimal("100000.05"));
        assertEquals(new BigDecimal("100.0001"), up.totalKzt());
        // 0.001 * 100000.04 = 100.00004 -> 100.0000
        FeeBreakdown down = model("525").compute(Venue.KASE, BigDecimal.ONE, new BigDecimal("100000.04"));
        assertEquals(new BigDecimal("100.0000"), down.totalKzt());
    }

    @Test
    void nonUsTinyNotionalRoundsToZero() {
        // 0.001 * 0.04 = 0.00004 -> 0.0000 ; 0.001 * 0.05 = 0.00005 -> 0.0001 ; there is no minimum fee
        assertEquals(new BigDecimal("0.0000"),
                model("525").compute(Venue.KASE, BigDecimal.ONE, new BigDecimal("0.04")).totalKzt());
        assertEquals(new BigDecimal("0.0001"),
                model("525").compute(Venue.KASE, BigDecimal.ONE, new BigDecimal("0.05")).totalKzt());
    }
}
