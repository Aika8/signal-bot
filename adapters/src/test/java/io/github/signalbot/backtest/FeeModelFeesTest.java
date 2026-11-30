package io.github.signalbot.backtest;

import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.persistence.FeeModel;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.lang.annotation.Annotation;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeeModelFeesTest {

    private final FxProperties fxProps = new FxProperties(new BigDecimal("525"), new BigDecimal("565"));
    private final PaperWalletProperties paperProps = new PaperWalletProperties(
            new BigDecimal("1000000"), new BigDecimal("0.001"),
            new BigDecimal("0.005"), new BigDecimal("1.00"), new BigDecimal("0.10"), 60);
    private final FxConverter fx = new FxConverter(fxProps);
    private final FeeModelFees fees = new FeeModelFees(new FeeModel(fx, paperProps), fx);

    @Test
    void hundredSharesAtFiftyUsdCostPerSharePlusPerOrderInUsd() {
        // per share 0.005 × 100 = 0.50 USD; per order 1.00 USD; total 1.50 USD
        // (FeeModel: 0.50 × 525 = 262.5 KZT + 525 KZT = 787.5 KZT; 787.5 / 525 = 1.50 USD)
        BigDecimal fee = fees.feeKzt(new BigDecimal("100"), new BigDecimal("5000"));
        assertEquals(0, fee.compareTo(new BigDecimal("1.50")), "fee was " + fee);
    }

    @Test
    void feeDoesNotDependOnNotionalForTheUsVenue() {
        BigDecimal small = fees.feeKzt(new BigDecimal("100"), new BigDecimal("10"));
        BigDecimal large = fees.feeKzt(new BigDecimal("100"), new BigDecimal("1000000"));
        assertEquals(0, small.compareTo(large));
    }

    @Test
    void feeIsTheFeeModelTotalConvertedBackToUsd() {
        FeeModel feeModel = new FeeModel(fx, paperProps);
        BigDecimal qty = new BigDecimal("37");
        BigDecimal notionalUsd = new BigDecimal("1234.56");
        BigDecimal expectedKzt = feeModel.compute(io.github.signalbot.domain.model.Venue.US, qty,
                notionalUsd.multiply(new BigDecimal("525"))).totalKzt();
        BigDecimal fee = fees.feeKzt(qty, notionalUsd);
        // 0.005 × 37 + 1.00 = 1.185 USD
        assertEquals(0, fee.compareTo(new BigDecimal("1.185")), "fee was " + fee);
        assertEquals(0, fee.multiply(new BigDecimal("525")).compareTo(expectedKzt));
    }

    @Test
    void classCarriesNoSpringAnnotation() {
        for (Annotation a : FeeModelFees.class.getAnnotations()) {
            String pkg = a.annotationType().getPackageName();
            assertFalse(pkg.startsWith("org.springframework"), "Spring annotation found: " + a);
        }
        assertFalse(FeeModelFees.class.isAnnotationPresent(Component.class));
        assertFalse(FeeModelFees.class.isAnnotationPresent(Service.class));
        assertTrue(io.github.signalbot.application.risk.FeeFunction.class.isAssignableFrom(FeeModelFees.class));
    }
}
