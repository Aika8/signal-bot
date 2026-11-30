package io.github.signalbot.application.risk;

import java.math.BigDecimal;

/**
 * One leg's estimated fee in KZT for a quantity and its KZT notional (D-010 §2). The caller binds the venue and the
 * fee rule; in live it is {@code FeeModel} for the US venue. The rule itself lives only in {@code FeeModel}.
 */
@FunctionalInterface
public interface FeeFunction {

    BigDecimal feeKzt(BigDecimal quantity, BigDecimal notionalKzt);
}
