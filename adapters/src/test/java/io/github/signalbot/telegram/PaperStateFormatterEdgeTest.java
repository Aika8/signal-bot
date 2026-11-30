package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountSnapshot;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Edge cases of {@link PaperStateFormatter}: nothing held, losses, zero cash, long symbols. */
class PaperStateFormatterEdgeTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    private final PaperStateFormatter formatter = new PaperStateFormatter();

    private static Position position(String secCode, String avg, String last, String marketValueKzt,
                                     String pnl, String pnlPct) {
        return new Position(secCode, null, Venue.US,
                new BigDecimal("3"), new BigDecimal("3"), new BigDecimal(avg), new BigDecimal(last),
                Ccy.USD, new BigDecimal(marketValueKzt), new BigDecimal(pnl), new BigDecimal(pnlPct),
                false, false, NOW);
    }

    private static AccountSnapshot snapshot(List<Position> positions, String totalKzt, List<CashBalance> cash) {
        return new AccountSnapshot(new Portfolio(positions, new BigDecimal(totalKzt), Map.of(), NOW), cash);
    }

    @Test
    void noPositionsAndNoCashFormatsWithoutException() {
        AccountSnapshot empty = snapshot(List.of(), "0", List.of());

        String text = assertDoesNotThrow(() -> formatter.format(empty));

        assertTrue(text.contains("Total: 0.00 KZT"));
        assertTrue(text.contains("No open positions."));
        assertTrue(text.endsWith("Cash:\n"));
    }

    @Test
    void pnlWithNoPositionsShowsZeroCount() {
        AccountSnapshot empty = snapshot(List.of(), "300000", List.of());

        String text = assertDoesNotThrow(() -> formatter.formatPnl(empty, BigDecimal.ZERO));

        assertTrue(text.contains("Realized today: 0.00 KZT"));
        assertTrue(text.endsWith("Open positions: 0"));
    }

    @Test
    void losingPositionShowsNegativePercent() {
        Position loser = position("MSFT", "400", "378.52", "567780", "-64.44", "-0.0537");
        AccountSnapshot snap = snapshot(List.of(loser), "567780",
                List.of(new CashBalance(Ccy.KZT, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));

        String text = assertDoesNotThrow(() -> formatter.format(snap));

        assertTrue(text.contains("- MSFT x3 @ 400 -> 378.52 USD (-5.37%) = 567780.00 KZT"), text);
    }

    @Test
    void negativeRealizedPnlKeepsMinusSign() {
        AccountSnapshot snap = snapshot(List.of(), "298500", List.of());

        String text = formatter.formatPnl(snap, new BigDecimal("-1500.005"));

        assertTrue(text.contains("Realized today: -1500.01 KZT"), text);
    }

    @Test
    void negativeTotalKeepsMinusSign() {
        AccountSnapshot snap = snapshot(List.of(), "-12.5", List.of());

        assertTrue(formatter.format(snap).contains("Total: -12.50 KZT"));
        assertTrue(formatter.formatPnl(snap, BigDecimal.ZERO).contains("Total: -12.50 KZT"));
    }

    @Test
    void lossRoundingToZeroPercentLosesItsSign() {
        // -0.00001 * 100 = -0.001, HALF_UP to 2 places is 0.00: BigDecimal has no negative zero.
        Position tiny = position("AAPL", "100", "99.999", "150000", "-0.003", "-0.00001");
        AccountSnapshot snap = snapshot(List.of(tiny), "150000", List.of());

        String text = formatter.format(snap);

        assertTrue(text.contains("(0.00%)"), text);
        assertFalse(text.contains("-0.00%"), text);
    }

    @Test
    void zeroCashBalanceFormatsAsZero() {
        AccountSnapshot snap = snapshot(List.of(), "0", List.of(
                new CashBalance(Ccy.KZT, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                new CashBalance(Ccy.USD, new BigDecimal("0.000"), new BigDecimal("0"), BigDecimal.ZERO)));

        String text = assertDoesNotThrow(() -> formatter.format(snap));

        assertTrue(text.contains("- KZT: 0.00 (0.00 KZT)\n"), text);
        assertTrue(text.contains("- USD: 0.00 (0.00 KZT)\n"), text);
    }

    @Test
    void negativeCashBalanceKeepsMinusSign() {
        AccountSnapshot snap = snapshot(List.of(), "0", List.of(
                new CashBalance(Ccy.USD, new BigDecimal("-1.2"), new BigDecimal("-630"), BigDecimal.ZERO)));

        assertTrue(formatter.format(snap).contains("- USD: -1.20 (-630.00 KZT)\n"));
    }

    @Test
    void longSymbolIsPrintedInFullOnOneLine() {
        String longCode = "VERYLONGINSTRUMENTCODE.WITH-SUFFIX_2026_SERIES_A_PREFERRED";
        Position p = position(longCode, "10", "9", "13500", "-3", "-0.10");
        AccountSnapshot snap = snapshot(List.of(p), "13500", List.of());

        String text = assertDoesNotThrow(() -> formatter.format(snap));

        String line = text.lines().filter(l -> l.startsWith("- " + longCode)).findFirst().orElseThrow();
        assertEquals("- " + longCode + " x3 @ 10 -> 9 USD (-10.00%) = 13500.00 KZT", line);
    }
}
