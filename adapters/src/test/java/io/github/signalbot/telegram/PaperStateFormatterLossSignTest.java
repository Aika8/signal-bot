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

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A loss that rounds to 0.00 % keeps its minus sign, so the operator still sees it is a loss (AUTO-20261201-21). */
class PaperStateFormatterLossSignTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private static String positionLine(String pnlPct) {
        Position p = new Position("AAPL", null, Venue.US,
                new BigDecimal("3"), new BigDecimal("3"), new BigDecimal("190"), new BigDecimal("190"),
                Ccy.USD, new BigDecimal("299250"), null, new BigDecimal(pnlPct), false, false, NOW);
        AccountSnapshot snap = new AccountSnapshot(
                new Portfolio(List.of(p), new BigDecimal("1000"), Map.of(), NOW),
                List.of(new CashBalance(Ccy.KZT, new BigDecimal("5"), new BigDecimal("5"), BigDecimal.ZERO)));
        return new PaperStateFormatter().format(snap).lines()
                .filter(l -> l.startsWith("- AAPL")).findFirst().orElseThrow();
    }

    @Test
    void tinyLossKeepsMinusSign() {
        assertEquals("- AAPL x3 @ 190 -> 190 USD (-0.00%) = 299250.00 KZT", positionLine("-0.00001"));
    }

    @Test
    void lossJustBelowRoundingThresholdKeepsMinusSign() {
        assertEquals("- AAPL x3 @ 190 -> 190 USD (-0.00%) = 299250.00 KZT", positionLine("-0.0000499"));
    }

    @Test
    void visibleLossIsUnchanged() {
        assertEquals("- AAPL x3 @ 190 -> 190 USD (-1.23%) = 299250.00 KZT", positionLine("-0.0123"));
    }

    @Test
    void lossRoundingToMinusOneHundredthIsUnchanged() {
        assertEquals("- AAPL x3 @ 190 -> 190 USD (-0.01%) = 299250.00 KZT", positionLine("-0.00005"));
    }

    @Test
    void exactZeroHasNoSign() {
        assertEquals("- AAPL x3 @ 190 -> 190 USD (0.00%) = 299250.00 KZT", positionLine("0"));
    }

    @Test
    void negativeZeroWithScaleHasNoSign() {
        assertEquals("- AAPL x3 @ 190 -> 190 USD (0.00%) = 299250.00 KZT", positionLine("-0.000"));
    }

    @Test
    void tinyGainHasNoSign() {
        assertEquals("- AAPL x3 @ 190 -> 190 USD (0.00%) = 299250.00 KZT", positionLine("0.00001"));
    }
}
