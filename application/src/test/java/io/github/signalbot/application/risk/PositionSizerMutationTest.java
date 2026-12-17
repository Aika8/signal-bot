package io.github.signalbot.application.risk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kills the mutants of {@link PositionSizer} that the existing tests let survive (SB-712, report
 * {@code docs/backlog/reports/SB-712.md}).
 */
class PositionSizerMutationTest {

    private final PositionSizer sizer = new PositionSizer(RiskLimits.defaults());

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    /*
     * Same numbers as the worked example of D-003 in PositionSizerTest:
     *   10 000 000 × 1 % = 100 000 budget; (100 − 96) × 500 = 2 000 per share;
     *   (100 000 − 3 000) / 2 000 = 48.5 → 48 shares from the risk rule.
     */
    private SizeDecision example(OptionalLong claude, long concentration, long cash) {
        return sizer.size(bd("10000000"), bd("100"), bd("96"), bd("500"), bd("3000"), claude, concentration, cash);
    }

    private IllegalArgumentException refused(BigDecimal total, BigDecimal fx, BigDecimal fees, OptionalLong claude,
                                             long concentration, long cash) {
        return assertThrows(IllegalArgumentException.class,
                () -> sizer.size(total, bd("100"), bd("96"), fx, fees, claude, concentration, cash));
    }

    // M3, M5: a total value of zero or below is refused, not sized to a rejection.
    @Test
    void zeroOrNegativeTotalValueIsRefused() {
        refused(BigDecimal.ZERO, bd("500"), bd("3000"), OptionalLong.empty(), 60, 200);
        refused(bd("-10000000"), bd("500"), bd("3000"), OptionalLong.empty(), 60, 200);
    }

    // M4, M5: an FX rate of zero is refused with IllegalArgumentException, not a division by zero.
    @Test
    void zeroFxRateIsRefused() {
        refused(bd("10000000"), BigDecimal.ZERO, bd("3000"), OptionalLong.empty(), 60, 200);
    }

    // M7: negative fees would enlarge the risk budget; they are refused.
    @Test
    void negativeFeesAreRefused() {
        refused(bd("10000000"), bd("500"), bd("-3000"), OptionalLong.empty(), 60, 200);
    }

    // M9: a negative Claude quantity is refused by its own check, which names it.
    @Test
    void negativeClaudeQuantityIsRefusedByName() {
        IllegalArgumentException e = refused(bd("10000000"), bd("500"), bd("3000"), OptionalLong.of(-1), 60, 200);
        assertTrue(e.getMessage().contains("claudeQty"), e.getMessage());
    }

    // M11: a negative concentration cap is refused by the caps check.
    @Test
    void negativeConcentrationCapIsRefusedAsACap() {
        IllegalArgumentException e = refused(bd("10000000"), bd("500"), bd("3000"), OptionalLong.empty(), -1, 200);
        assertTrue(e.getMessage().contains("caps"), e.getMessage());
    }

    // M10: a negative cash cap is refused by the caps check.
    @Test
    void negativeCashCapIsRefusedAsACap() {
        IllegalArgumentException e = refused(bd("10000000"), bd("500"), bd("3000"), OptionalLong.empty(), 60, -1);
        assertTrue(e.getMessage().contains("caps"), e.getMessage());
    }

    // M21: a concentration cap equal to the risk size is not reported as CONCENTRATION.
    @Test
    void concentrationEqualToTheRiskSizeIsNotReportedAsConcentration() {
        SizeDecision d = example(OptionalLong.empty(), 48, 200);

        assertEquals(48L, d.quantity());
        assertEquals(SizeDecision.RISK, d.limitedBy());
    }

    // M22: a cash cap equal to the risk size is not reported as CASH.
    @Test
    void cashEqualToTheRiskSizeIsNotReportedAsCash() {
        SizeDecision d = example(OptionalLong.empty(), 60, 48);

        assertEquals(48L, d.quantity());
        assertEquals(SizeDecision.RISK, d.limitedBy());
    }

    // M22: on a tie between the concentration and the cash cap, the earlier bound is reported.
    @Test
    void cashEqualToTheConcentrationCapKeepsConcentration() {
        SizeDecision d = example(OptionalLong.empty(), 30, 30);

        assertEquals(30L, d.quantity());
        assertEquals(SizeDecision.CONCENTRATION, d.limitedBy());
    }

    /*
     * M35: a risk size above Long.MAX_VALUE is clamped, not an ArithmeticException.
     *   10^30 × 1 % = 10^28 budget; (100.01 − 100) × 1 = 0.01 per share; 10^28 / 0.01 = 10^30 > Long.MAX_VALUE.
     */
    @Test
    void riskSizeAboveLongRangeIsClamped() {
        SizeDecision d = sizer.size(bd("1E30"), bd("100.01"), bd("100"), BigDecimal.ONE, BigDecimal.ZERO,
                OptionalLong.empty(), Long.MAX_VALUE, Long.MAX_VALUE);

        assertEquals(Long.MAX_VALUE, d.quantity());
        assertEquals(SizeDecision.RISK, d.limitedBy());
        assertNull(d.rejection());
    }

    // M35: the same huge risk size still yields to a small cap.
    @Test
    void riskSizeAboveLongRangeStillYieldsToTheCashCap() {
        SizeDecision d = sizer.size(bd("1E30"), bd("100.01"), bd("100"), BigDecimal.ONE, BigDecimal.ZERO,
                OptionalLong.empty(), Long.MAX_VALUE, 10);

        assertEquals(10L, d.quantity());
        assertEquals(SizeDecision.CASH, d.limitedBy());
    }
}
