package io.github.signalbot.application.risk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuySizingTest {

    private final BuySizing sizing = new BuySizing(new PositionSizer(RiskLimits.defaults()));
    private final List<BigDecimal[]> feeCalls = new ArrayList<>();

    /** A US-style one leg: 2.5 KZT per share + 500 KZT per order (0.005 USD and 1 USD at 500 KZT/USD). */
    private final FeeFunction fees = (qty, notionalKzt) -> {
        feeCalls.add(new BigDecimal[]{qty, notionalKzt});
        return new BigDecimal("2.5").multiply(qty).add(new BigDecimal("500"));
    };

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static void assertAmount(String expected, BigDecimal actual) {
        assertEquals(0, bd(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
    }

    private SizeDecision size(String claudeQty, String heldKzt, String spendableKzt) {
        return sizing.size(bd("10000000"), bd("100"), bd("96"), bd("500"),
                claudeQty == null ? null : bd(claudeQty), bd(heldKzt), bd("0.30"), bd(spendableKzt), fees);
    }

    /*
     * By hand: total 10 000 000 KZT, entry 100 USD, stop 96 USD, 500 KZT/USD
     *   price 50 000 KZT, risk per share 2 000 KZT, risk budget 1 % = 100 000 KZT
     *   concentration: (10 000 000 × 0.30 − 0) / 50 000 = 60; cash: 5 000 000 / 50 000 = 100; Claude 100.7 → 100
     *   pass 1 (no fees): 100 000 / 2 000 = 50, limited by RISK
     *   one leg for 50 shares (notional 2 500 000): 50 × 2.5 + 500 = 625; round trip 1 250
     *   pass 2: (100 000 − 1 250) / 2 000 = 49.375 → 49, risk 98 000
     */
    @Test
    void handComputedExampleWithFees() {
        SizeDecision d = size("100.7", "0", "5000000");

        assertEquals(49L, d.quantity());
        assertEquals(SizeDecision.RISK, d.limitedBy());
        assertAmount("98000", d.riskKzt());
        assertEquals(1, feeCalls.size());
        assertAmount("50", feeCalls.get(0)[0]);
        assertAmount("2500000", feeCalls.get(0)[1]);
    }

    /*
     * Round trip, not one leg: same inputs, a flat one-leg fee of 1 500 KZT
     *   pass 1: 50 shares, as above
     *   one leg 1 500 → (100 000 − 1 500) / 2 000 = 49.25 → 49 (what a missing × 2 would give)
     *   round trip 3 000 → (100 000 − 3 000) / 2 000 = 48.5 → 48, risk 96 000
     */
    @Test
    void feeIsChargedForBothLegs() {
        FeeFunction flat = (qty, notionalKzt) -> bd("1500");
        SizeDecision d = sizing.size(bd("10000000"), bd("100"), bd("96"), bd("500"),
                bd("100.7"), bd("0"), bd("0.30"), bd("5000000"), flat);

        assertEquals(48L, d.quantity());
        assertEquals(SizeDecision.RISK, d.limitedBy());
        assertAmount("96000", d.riskKzt());
    }

    /* held 1 000 000: (3 000 000 − 1 000 000) / 50 000 = 40; fee asked for 40 shares, notional 2 000 000. */
    @Test
    void concentrationCapSubtractsWhatIsHeld() {
        SizeDecision d = size(null, "1000000", "5000000");

        assertEquals(40L, d.quantity());
        assertEquals(SizeDecision.CONCENTRATION, d.limitedBy());
        assertAmount("40", feeCalls.get(0)[0]);
        assertAmount("2000000", feeCalls.get(0)[1]);
    }

    /* cash 1 234 567 / 50 000 = 24.69 → 24 */
    @Test
    void cashCapIsFloored() {
        SizeDecision d = size(null, "0", "1234567");

        assertEquals(24L, d.quantity());
        assertEquals(SizeDecision.CASH, d.limitedBy());
    }

    @Test
    void claudeQuantityIsFlooredAndOnlyLowers() {
        SizeDecision d = size("7.9", "0", "5000000");

        assertEquals(7L, d.quantity());
        assertEquals(SizeDecision.CLAUDE, d.limitedBy());
    }

    @Test
    void negativeClaudeQuantityRejects() {
        SizeDecision d = size("-3", "0", "5000000");

        assertTrue(d.rejected());
        assertEquals(SizeDecision.CLAUDE, d.limitedBy());
    }

    @Test
    void rejectedBeforeFeesNeverAsksForFees() {
        SizeDecision d = size(null, "0", "10000");

        assertTrue(d.rejected());
        assertEquals(SizeDecision.CASH, d.limitedBy());
        assertTrue(feeCalls.isEmpty());
    }

    @Test
    void heldAboveTheCapLeavesNoShares() {
        SizeDecision d = size(null, "3500000", "5000000");

        assertTrue(d.rejected());
        assertEquals(SizeDecision.CONCENTRATION, d.limitedBy());
    }
}
