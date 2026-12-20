package io.github.signalbot.backtest;

import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.persistence.FeeModel;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The backtest's fee function (D-010 §2): fees are counted the way the paper wallet counts them, through
 * {@link FeeModel} for the US venue, never by a second formula.
 *
 * <p>{@link FeeFunction}'s amounts are in the account's currency (see its Javadoc), and the backtest account is in
 * USD (D-010 §2: it sizes with {@code BuySizing} at fx 1), so despite the method name {@code feeKzt} the notional and
 * the returned fee are USD here: the USD notional is converted to KZT with {@code FxConverter.rateOf(USD)},
 * {@code FeeModel.compute(Venue.US, qty, notionalKzt)} gives the fee in KZT, and that fee is converted back to USD
 * (scale 4, HALF_UP — the scale {@code FeeModel} uses).
 */
public final class FeeModelFees implements FeeFunction {

    static final int USD_SCALE = 4;

    private final FeeModel feeModel;
    private final FxConverter fx;

    public FeeModelFees(FeeModel feeModel, FxConverter fx) {
        this.feeModel = Objects.requireNonNull(feeModel, "feeModel");
        this.fx = Objects.requireNonNull(fx, "fx");
    }

    /**
     * @param quantity    shares in the leg
     * @param notionalUsd the leg's notional in USD (the backtest account's currency)
     * @return the leg's fee in USD
     */
    @Override
    public BigDecimal feeKzt(BigDecimal quantity, BigDecimal notionalUsd) {
        BigDecimal usdKzt = fx.rateOf(Ccy.USD);
        BigDecimal notionalKzt = notionalUsd.multiply(usdKzt);
        BigDecimal feeKzt = feeModel.compute(Venue.US, quantity, notionalKzt).totalKzt();
        return feeKzt.divide(usdKzt, USD_SCALE, RoundingMode.HALF_UP);
    }
}
