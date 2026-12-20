package io.github.signalbot.application.risk;

import java.math.BigDecimal;

/**
 * One leg's estimated fee for a quantity and its notional (D-010 §2), with both amounts in the <b>account's
 * currency</b>: KZT in the live path ({@code BuySizing} for the paper wallet), USD in the backtest (its account is in
 * USD and sizes at fx 1, see {@code SimulationConfig} and {@code FeeModelFees}). The method name {@code feeKzt} is
 * historical and does not mean the amounts are always KZT; never mix the returned fee with an amount in another
 * currency without converting it through {@code FxConverter}.
 *
 * <p>The caller binds the venue and the fee rule; in live it is {@code FeeModel} for the US venue. The rule itself
 * lives only in {@code FeeModel}.
 */
@FunctionalInterface
public interface FeeFunction {

    /**
     * @param quantity shares in the leg
     * @param notional the leg's notional in the account's currency (KZT live, USD in the backtest)
     * @return the leg's fee in the same currency as {@code notional}
     */
    BigDecimal feeKzt(BigDecimal quantity, BigDecimal notional);
}
