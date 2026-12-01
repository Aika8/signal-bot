package io.github.signalbot.application.backtest;

import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.RiskLimits;

import java.math.BigDecimal;

/**
 * The settings of one {@link Simulation} run (D-010 §3, §8). One currency: the account is in the instruments'
 * currency (USD), so the FX rate is 1 and the {@link FeeFunction}'s "KZT" amounts are USD.
 *
 * @param startEquity the cash the run starts with, positive
 * @param trailing    {@code true} arms the trailing take-profit of D-004 ({@code TrailingPolicy}) beside the stop;
 *                    {@code false} arms the stop only
 * @param slippageBps adverse slippage per side in basis points; must equal {@link BarFills#SLIPPAGE_BPS}, because
 *                    the exits are filled by {@link BarFills} with that constant (Backlog run, BT-011)
 * @param fees        one leg's fee on raw shares and the raw notional
 * @param limits      the risk per trade and the concentration cap used by {@code BuySizing} (D-003)
 */
public record SimulationConfig(BigDecimal startEquity, boolean trailing, int slippageBps, FeeFunction fees,
                               RiskLimits limits) {

    /** @throws IllegalArgumentException if a field is null, the equity is not positive or the slippage differs */
    public SimulationConfig {
        if (startEquity == null || fees == null || limits == null) {
            throw new IllegalArgumentException("startEquity, fees and limits are required");
        }
        if (startEquity.signum() <= 0) {
            throw new IllegalArgumentException("startEquity must be positive, was " + startEquity);
        }
        if (slippageBps != BarFills.SLIPPAGE_BPS) {
            throw new IllegalArgumentException("slippage must be " + BarFills.SLIPPAGE_BPS
                    + " bps, the exits' slippage (BarFills), was " + slippageBps);
        }
    }

    /** @return the factor an entry price is multiplied by: {@code 1 + slippageBps / 10 000} (a buy pays more) */
    BigDecimal entryFactor() {
        return BigDecimal.ONE.add(BigDecimal.valueOf(slippageBps).movePointLeft(4));
    }
}
