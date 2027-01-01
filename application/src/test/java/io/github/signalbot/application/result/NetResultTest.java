package io.github.signalbot.application.result;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NetResultTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static NetResult result(String now, String tax, String claudeUsd, String rateNow, String spyGrowth) {
        return new NetResult(bd("1000000"), bd(now), bd("5000"), bd(tax), bd(claudeUsd), bd("500"), bd(rateNow),
                bd(spyGrowth));
    }

    @Test
    void taxAndClaudeAreSubtractedAndFeesAreNotSubtractedTwice() {
        NetResult r = result("1030000", "2000", "10", "500", "1.02");

        assertEquals(0, bd("23000").compareTo(r.netKzt()));   // 30000 - 2000 - 10 x 500
        assertEquals(bd("2.30"), r.netPct());
        assertEquals(0, bd("20000").compareTo(r.spyKzt()));
        assertEquals(bd("0.30"), r.aheadPct());
    }

    @Test
    void theDollarRateMovesSpyInTenge() {
        NetResult r = result("1000000", "0", "0", "550", "1.00");

        assertEquals(bd("10.00"), r.spyPct());
        assertEquals(bd("0.00"), r.spyUsdPct());
        assertEquals(bd("-10.00"), r.aheadPct());
    }

    @Test
    void aStartWithoutMoneyIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new NetResult(BigDecimal.ZERO, bd("1"), bd("0"), bd("0"),
                bd("0"), bd("500"), bd("500"), bd("1")));
    }
}
