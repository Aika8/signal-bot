package io.github.signalbot.persistence;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.domain.model.FeeBreakdown;
import io.github.signalbot.domain.model.Venue;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Properties of {@link FeeModel} over many random inputs (fixed seed, so a failure is reproducible). Single edges
 * live in {@link FeeModelEdgeTest}; this class only checks rules that must hold for every input. Fee parameters are
 * the values of {@code application.yml} (0.005 USD/share, 1.00 USD/order, 0.1 % non-US); the USD/KZT rate varies
 * per case so the properties do not hinge on one rate.
 */
class FeeModelPropertyTest {

    private static final int CASES = 1_000;
    private static final long SEED = 230L;
    private static final BigDecimal TOLERANCE = new BigDecimal("0.0001");
    private static final Venue[] PERCENTAGE_VENUES = {Venue.KASE, Venue.KASE_GLOBAL};

    private static FeeModel model(BigDecimal usdKzt) {
        FxConverter fx = new FxConverter(new FxProperties(usdKzt, new BigDecimal("565")));
        PaperWalletProperties props = new PaperWalletProperties(
                new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
        return new FeeModel(fx, props);
    }

    /** USD/KZT between 300.00 and 700.00. */
    private static BigDecimal rate(Random random) {
        return BigDecimal.valueOf(30_000 + random.nextInt(40_001), 2);
    }

    /** Quantity between 0.00 and 100 000.00 shares, whole or fractional. */
    private static BigDecimal quantity(Random random) {
        return random.nextBoolean()
                ? BigDecimal.valueOf(random.nextInt(100_001))
                : BigDecimal.valueOf(random.nextInt(10_000_001), 2);
    }

    /** Notional between 0.00 and 1 000 000 000.00 KZT. */
    private static BigDecimal notional(Random random) {
        return BigDecimal.valueOf(Math.floorMod(random.nextLong(), 100_000_000_001L), 2);
    }

    private static void assertNonNegativeAndAddsUp(FeeBreakdown fee, String context) {
        assertTrue(fee.perShareKzt().signum() >= 0, context + ": perShare " + fee.perShareKzt());
        assertTrue(fee.perOrderKzt().signum() >= 0, context + ": perOrder " + fee.perOrderKzt());
        assertTrue(fee.percentageKzt().signum() >= 0, context + ": percentage " + fee.percentageKzt());
        assertTrue(fee.totalKzt().signum() >= 0, context + ": total " + fee.totalKzt());
        BigDecimal parts = fee.perShareKzt().add(fee.perOrderKzt()).add(fee.percentageKzt());
        assertEquals(0, parts.compareTo(fee.totalKzt()), context + ": parts " + parts + " vs total " + fee.totalKzt());
    }

    @Test
    void noFeeIsNegativeAndThePartsAddUpToTheTotal() {
        Random random = new Random(SEED);
        for (int i = 0; i < CASES; i++) {
            FeeModel model = model(rate(random));
            BigDecimal qty = quantity(random);
            BigDecimal notional = notional(random);
            for (Venue venue : Venue.values()) {
                assertNonNegativeAndAddsUp(model.compute(venue, qty, notional),
                        "case " + i + " " + venue + " qty=" + qty + " notional=" + notional);
            }
        }
    }

    @Test
    void usFeeGrowsWithQuantity() {
        Random random = new Random(SEED + 1);
        for (int i = 0; i < CASES; i++) {
            FeeModel model = model(rate(random));
            BigDecimal a = quantity(random);
            BigDecimal b = quantity(random);
            if (a.compareTo(b) == 0) {
                b = b.add(BigDecimal.ONE);
            }
            BigDecimal smaller = a.min(b);
            BigDecimal larger = a.max(b);
            BigDecimal notional = notional(random);
            FeeBreakdown low = model.compute(Venue.US, smaller, notional);
            FeeBreakdown high = model.compute(Venue.US, larger, notional);
            String context = "case " + i + " qty " + smaller + " -> " + larger;
            assertTrue(high.totalKzt().compareTo(low.totalKzt()) > 0,
                    context + ": total " + low.totalKzt() + " -> " + high.totalKzt());
            assertTrue(high.perShareKzt().compareTo(low.perShareKzt()) > 0,
                    context + ": perShare " + low.perShareKzt() + " -> " + high.perShareKzt());
            assertEquals(low.perOrderKzt(), high.perOrderKzt(), context + ": perOrder");
        }
    }

    @Test
    void usFeeNeverDependsOnTheNotional() {
        Random random = new Random(SEED + 2);
        for (int i = 0; i < CASES; i++) {
            FeeModel model = model(rate(random));
            BigDecimal qty = quantity(random);
            BigDecimal first = notional(random);
            BigDecimal second = notional(random);
            assertEquals(model.compute(Venue.US, qty, first), model.compute(Venue.US, qty, second),
                    "case " + i + " qty=" + qty + " notional " + first + " vs " + second);
        }
    }

    @Test
    void percentageFeeOfTwiceTheNotionalIsTwiceTheFee() {
        Random random = new Random(SEED + 3);
        for (int i = 0; i < CASES; i++) {
            FeeModel model = model(rate(random));
            Venue venue = PERCENTAGE_VENUES[random.nextInt(PERCENTAGE_VENUES.length)];
            BigDecimal qty = quantity(random);
            BigDecimal notional = notional(random);
            BigDecimal once = model.compute(venue, qty, notional).percentageKzt();
            BigDecimal twice = model.compute(venue, qty, notional.multiply(BigDecimal.TWO)).percentageKzt();
            BigDecimal gap = twice.subtract(once.multiply(BigDecimal.TWO)).abs();
            assertTrue(gap.compareTo(TOLERANCE) <= 0,
                    "case " + i + " " + venue + " notional=" + notional + ": " + once + " x2 vs " + twice);
        }
    }
}
