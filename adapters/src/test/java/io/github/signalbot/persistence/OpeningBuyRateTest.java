package io.github.signalbot.persistence;

import io.github.signalbot.persistence.TradeQueryStore.OpeningBuy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** D-016: a stop at exactly 1R stays 1R when the tenge moved between the BUY and the SELL. */
class OpeningBuyRateTest {

    @Test
    void theRiskAndTheFeeMoveWithTheRate() {
        OpeningBuy buy = new OpeningBuy(BigDecimal.TEN, new BigDecimal("22500"), new BigDecimal("900"),
                new BigDecimal("450")).at(new BigDecimal("500"));

        assertEquals(new BigDecimal("25000.0000"), buy.riskKzt());   // 50 USD at 500
        assertEquals(new BigDecimal("1000.0000"), buy.feeTotalKzt());
    }

    @Test
    void theSameOrAnUnknownRateChangesNothing() {
        OpeningBuy same = new OpeningBuy(BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("450.000000"));
        OpeningBuy unknown = new OpeningBuy(BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE);

        assertSame(same, same.at(new BigDecimal("450")));
        assertSame(unknown, unknown.at(new BigDecimal("450")));
    }
}
