package io.github.signalbot.application.backtest;

import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.domain.model.EarningsEvent;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The settings of one {@link Simulation} run (D-010 §2, §3, §8). One currency: the account is in the instruments'
 * currency (USD), so the FX rate is 1 and the {@link FeeFunction}'s "KZT" amounts are USD.
 *
 * <p>{@link #builder} starts from the D-010 defaults: trailing on, {@link RiskLimits#defaults()}, slippage
 * {@link BarFills#SLIPPAGE_BPS}, no earnings data.
 *
 * @param startEquity the cash the run starts with, positive
 * @param trailing    {@code true} arms the trailing take-profit of D-004 ({@code TrailingPolicy}) beside the stop;
 *                    {@code false} arms the stop only
 * @param slippageBps adverse slippage per side in basis points; must equal {@link BarFills#SLIPPAGE_BPS}, because
 *                    the exits are filled by {@link BarFills} with that constant (Backlog run, BT-011)
 * @param fees        one leg's fee on raw shares and the raw notional
 * @param limits      the risk per trade and the concentration cap used by {@code BuySizing} (D-003), and the limits
 *                    {@code RiskLimitEvaluator} checks every entry against
 * @param earnings    per symbol, its earnings dates for the blackout of D-006; {@code null} means no earnings data,
 *                    so the blackout is not applied (the result says so); a symbol missing from the map has none
 * @param exitLimitPct {@code null}: an exit sells at the market (D-010 §3); otherwise it is a stop-limit order whose
 *                    limit is this fraction below the level that fired, in {@code [0, 1)} (D-012,
 *                    {@link BarFills#limitExit})
 * @param monthlyCost what the account pays the broker each calendar month (a subscription), {@code >= 0}; taken from
 *                    the cash on the month's first trading day, not part of any trade's R (D-012)
 */
public record SimulationConfig(BigDecimal startEquity, boolean trailing, int slippageBps, FeeFunction fees,
                               RiskLimits limits, Map<String, List<EarningsEvent>> earnings,
                               BigDecimal exitLimitPct, BigDecimal monthlyCost) {

    /**
     * The earnings blackout of D-006 in trading days, today included. Starting value (D-005): the same 2 as the
     * live {@code signalbot.risk.earnings-blackout-trading-days}; not a run parameter (D-010: making a starting
     * value a parameter of a run is a later decision).
     */
    public static final int EARNINGS_BLACKOUT_TRADING_DAYS = 2;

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
        if (exitLimitPct != null && (exitLimitPct.signum() < 0 || exitLimitPct.compareTo(BigDecimal.ONE) >= 0)) {
            throw new IllegalArgumentException("exitLimitPct must be in [0, 1), was " + exitLimitPct);
        }
        if (monthlyCost == null || monthlyCost.signum() < 0) {
            throw new IllegalArgumentException("monthlyCost must be >= 0, was " + monthlyCost);
        }
        if (earnings != null) {
            Map<String, List<EarningsEvent>> copy = new TreeMap<>();
            earnings.forEach((symbol, events) -> copy.put(Objects.requireNonNull(symbol, "earnings symbol"),
                    List.copyOf(Objects.requireNonNull(events, "earnings of " + symbol))));
            earnings = Map.copyOf(copy);
        }
    }

    /** Market exits and no monthly cost: the settings of D-010. */
    public SimulationConfig(BigDecimal startEquity, boolean trailing, int slippageBps, FeeFunction fees,
                            RiskLimits limits, Map<String, List<EarningsEvent>> earnings) {
        this(startEquity, trailing, slippageBps, fees, limits, earnings, null, BigDecimal.ZERO);
    }

    /** The settings of BT-011: no earnings data. */
    public SimulationConfig(BigDecimal startEquity, boolean trailing, int slippageBps, FeeFunction fees,
                            RiskLimits limits) {
        this(startEquity, trailing, slippageBps, fees, limits, null);
    }

    /** @return a builder with the D-010 defaults for everything but the start equity and the fees */
    public static Builder builder(BigDecimal startEquity, FeeFunction fees) {
        return new Builder(startEquity, fees);
    }

    /** @return the factor an entry price is multiplied by: {@code 1 + slippageBps / 10 000} (a buy pays more) */
    BigDecimal entryFactor() {
        return BigDecimal.ONE.add(BigDecimal.valueOf(slippageBps).movePointLeft(4));
    }

    /** Builds a {@link SimulationConfig}; every setter is optional. */
    public static final class Builder {
        private final BigDecimal startEquity;
        private final FeeFunction fees;
        private boolean trailing = true;
        private int slippageBps = BarFills.SLIPPAGE_BPS;
        private RiskLimits limits = RiskLimits.defaults();
        private Map<String, List<EarningsEvent>> earnings;
        private BigDecimal exitLimitPct;
        private BigDecimal monthlyCost = BigDecimal.ZERO;

        private Builder(BigDecimal startEquity, FeeFunction fees) {
            this.startEquity = startEquity;
            this.fees = fees;
        }

        public Builder trailing(boolean trailing) {
            this.trailing = trailing;
            return this;
        }

        public Builder slippageBps(int slippageBps) {
            this.slippageBps = slippageBps;
            return this;
        }

        public Builder limits(RiskLimits limits) {
            this.limits = limits;
            return this;
        }

        /** @param earnings per symbol, its earnings dates; {@code null} = no earnings data */
        public Builder earnings(Map<String, List<EarningsEvent>> earnings) {
            this.earnings = earnings;
            return this;
        }

        /** @param exitLimitPct the stop-limit order's distance below the level; {@code null} = sell at the market */
        public Builder exitLimitPct(BigDecimal exitLimitPct) {
            this.exitLimitPct = exitLimitPct;
            return this;
        }

        /** @param monthlyCost the broker subscription in the account's currency, per calendar month */
        public Builder monthlyCost(BigDecimal monthlyCost) {
            this.monthlyCost = monthlyCost;
            return this;
        }

        public SimulationConfig build() {
            return new SimulationConfig(startEquity, trailing, slippageBps, fees, limits, earnings, exitLimitPct,
                    monthlyCost);
        }
    }
}
