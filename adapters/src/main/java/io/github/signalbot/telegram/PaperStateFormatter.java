package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountSnapshot;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Position;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/** Renders a paper-account snapshot as a Telegram message. Pure and testable. */
@Component
public class PaperStateFormatter {

    private static final String NA = "n/a";

    public String format(AccountSnapshot snapshot) {
        StringBuilder sb = new StringBuilder();
        sb.append("Paper portfolio\n");
        sb.append("Total: ").append(money(snapshot.portfolio().totalValueKzt())).append(" KZT\n");
        appendConfiguredFx(sb, snapshot.portfolio().fxRates());

        if (snapshot.portfolio().positions().isEmpty()) {
            sb.append("\nNo open positions.\n");
        } else {
            sb.append("\nPositions:\n");
            for (Position p : snapshot.portfolio().positions()) {
                sb.append("- ").append(p.secCode())
                        .append(" x").append(stripZeros(p.quantity()))
                        .append(" @ ").append(stripZeros(p.avgEntryPrice()))
                        .append(" -> ").append(priceOrNa(p.lastPrice()))
                        .append(" ").append(p.priceCurrency())
                        .append(" (").append(pctOrNa(p.unrealizedPnlPct())).append(")")
                        .append(" = ").append(moneyOrNa(p.marketValueKzt())).append(" KZT\n");
            }
        }

        sb.append("\nCash:\n");
        for (CashBalance c : snapshot.cash()) {
            sb.append("- ").append(c.currency()).append(": ").append(moneyOrNa(c.balance()))
                    .append(" (").append(moneyOrNa(c.balanceKzt())).append(" KZT)\n");
        }
        return sb.toString();
    }

    public String formatPnl(AccountSnapshot snapshot, BigDecimal realizedToday) {
        return formatPnl(snapshot, realizedToday, null);
    }

    /**
     * As {@link #formatPnl(AccountSnapshot, BigDecimal)}, plus the tax accrued over all time (tax_ledger). Cash is
     * credited the full proceeds, so the line says the tax is not taken from cash. {@code null}: no line
     * (AUTO-20261204-3).
     */
    public String formatPnl(AccountSnapshot snapshot, BigDecimal realizedToday, BigDecimal taxAccrued) {
        StringBuilder sb = new StringBuilder();
        sb.append("Paper P&L\n");
        sb.append("Total: ").append(money(snapshot.portfolio().totalValueKzt())).append(" KZT\n");
        // The amount is daily_pnl.realized_pnl: gross of fees and the accrued tax, per Asia/Almaty calendar day
        // (PaperWalletImpl, SignalBotTelegramBot). The label says so; the booking is unchanged (AUTO-20261201-14).
        sb.append("Realized today: ").append(money(realizedToday)).append(" KZT")
                .append(" (Almaty day; before fees and tax)\n");
        if (taxAccrued != null) {
            sb.append("Tax accrued (all time, not taken from cash): ").append(money(taxAccrued)).append(" KZT\n");
        }
        sb.append("Open positions: ").append(snapshot.portfolio().positions().size());
        return sb.toString();
    }

    /**
     * The USD rate every KZT value above was computed with. It is a fixed config value, not a live quote, so the
     * line says "configured" (AUTO-20261201-15). No USD rate: no line.
     */
    private static void appendConfiguredFx(StringBuilder sb, Map<Ccy, BigDecimal> fxRates) {
        BigDecimal usd = fxRates == null ? null : fxRates.get(Ccy.USD);
        if (usd != null) {
            sb.append("FX (configured): 1 USD = ").append(money(usd)).append(" KZT\n");
        }
    }

    /** Position line only: an unknown last price is "n/a", not 0 (AUTO-20261211-11, D-001). */
    private static String priceOrNa(BigDecimal value) {
        return value == null ? NA : stripZeros(value);
    }

    /** Position and cash lines: an unknown amount is "n/a", not 0 (AUTO-20261217-8, D-001). */
    private static String moneyOrNa(BigDecimal value) {
        return value == null ? NA : money(value);
    }

    /** Position line only: an unknown P&amp;L percent is "n/a", not 0%. */
    private static String pctOrNa(BigDecimal fraction) {
        return fraction == null ? NA : pct(fraction);
    }

    private static String money(BigDecimal value) {
        return value == null ? "0" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String stripZeros(BigDecimal value) {
        return value == null ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private static String pct(BigDecimal fraction) {
        if (fraction == null) {
            return "0%";
        }
        BigDecimal rounded = fraction.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP);
        // BigDecimal has no negative zero: a loss that rounds to 0.00 would lose its sign (AUTO-20261201-21).
        String sign = fraction.signum() < 0 && rounded.signum() == 0 ? "-" : "";
        return sign + rounded.toPlainString() + "%";
    }
}
