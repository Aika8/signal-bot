package io.github.signalbot.application.risk;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * The whole BUY sizing of the live path (D-003, D-010 §2), moved from {@code LiveDecisionHandler} so the backtest
 * calls the same code. Pure: the caller passes the FX rate, the free cash and a {@link FeeFunction}.
 *
 * <pre>
 * priceKzt         = entry × fxToKzt
 * concentrationQty = floor((total × maxSingleSymbolPct − heldKzt) / priceKzt), 0 when not positive
 * cashQty          = floor(spendableKzt / priceKzt), 0 when not positive
 * pass 1           = PositionSizer without fees
 * roundTripKzt     = 2 × fee(pass-1 quantity, priceKzt × pass-1 quantity)
 * pass 2           = PositionSizer with roundTripKzt
 * </pre>
 *
 * Fees only lower the size, so estimating them at the pass-1 quantity never under-counts them.
 */
public final class BuySizing {

    private final PositionSizer sizer;

    public BuySizing(PositionSizer sizer) {
        this.sizer = Objects.requireNonNull(sizer, "sizer");
    }

    /**
     * @param total              total portfolio value, KZT, positive
     * @param entry              entry price, instrument currency
     * @param stop               stop price, instrument currency, below {@code entry}
     * @param fxToKzt            KZT per unit of the instrument currency
     * @param claudeQty          Claude's quantity (an upper bound, floored to whole shares, negative counts as 0);
     *                           {@code null} when Claude gave none
     * @param heldKzt            market value already held in the symbol, KZT
     * @param maxSingleSymbolPct max fraction of {@code total} in one symbol
     * @param spendableKzt       free cash, KZT, net of reservations
     * @param fees               one leg's fee
     */
    public SizeDecision size(BigDecimal total, BigDecimal entry, BigDecimal stop, BigDecimal fxToKzt,
                             BigDecimal claudeQty, BigDecimal heldKzt, BigDecimal maxSingleSymbolPct,
                             BigDecimal spendableKzt, FeeFunction fees) {
        Objects.requireNonNull(fees, "fees");
        BigDecimal priceKzt = entry.multiply(fxToKzt);
        OptionalLong claude = claudeQty == null ? OptionalLong.empty()
                : OptionalLong.of(wholeShares(claudeQty.max(BigDecimal.ZERO)));
        long concentrationQty = sharesFor(total.multiply(maxSingleSymbolPct).subtract(heldKzt), priceKzt);
        long cashQty = sharesFor(spendableKzt, priceKzt);

        SizeDecision beforeFees = sizer.size(total, entry, stop, fxToKzt, BigDecimal.ZERO, claude,
                concentrationQty, cashQty);
        if (beforeFees.rejected()) {
            return beforeFees;
        }
        BigDecimal qty = BigDecimal.valueOf(beforeFees.quantity());
        BigDecimal notionalKzt = priceKzt.multiply(qty);
        BigDecimal roundTripKzt = fees.feeKzt(qty, notionalKzt).multiply(BigDecimal.TWO);
        return sizer.size(total, entry, stop, fxToKzt, roundTripKzt, claude, concentrationQty, cashQty);
    }

    static long sharesFor(BigDecimal amountKzt, BigDecimal priceKzt) {
        if (amountKzt.signum() <= 0 || priceKzt.signum() <= 0) {
            return 0;
        }
        return wholeShares(amountKzt.divide(priceKzt, 0, RoundingMode.FLOOR));
    }

    private static long wholeShares(BigDecimal value) {
        BigDecimal floor = value.setScale(0, RoundingMode.FLOOR);
        return floor.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0 ? Long.MAX_VALUE : floor.longValueExact();
    }
}
