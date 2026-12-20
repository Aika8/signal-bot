package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountSnapshot;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** /portfolio names the configured USD/KZT rate it valued with, right after the Total line (AUTO-20261201-15). */
class PaperStateFormatterFxLineTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private static String format(Map<Ccy, BigDecimal> fxRates) {
        AccountSnapshot snap = new AccountSnapshot(
                new Portfolio(List.of(), new BigDecimal("300000"), fxRates, NOW),
                List.of(new CashBalance(Ccy.KZT, new BigDecimal("300000"), new BigDecimal("300000"), BigDecimal.ZERO)));
        return new PaperStateFormatter().format(snap);
    }

    @Test
    void usdRateLineFollowsTotal() {
        List<String> lines = format(Map.of(Ccy.USD, new BigDecimal("525"))).lines().toList();
        assertEquals("Total: 300000.00 KZT", lines.get(1));
        assertEquals("FX (configured): 1 USD = 525.00 KZT", lines.get(2));
    }

    @Test
    void rateIsRoundedHalfUpToTwoDecimals() {
        List<String> lines = format(Map.of(Ccy.USD, new BigDecimal("512.345"))).lines().toList();
        assertEquals("FX (configured): 1 USD = 512.35 KZT", lines.get(2));
    }

    @Test
    void noUsdKeyGivesNoFxLine() {
        assertFalse(format(Map.of(Ccy.KZT, BigDecimal.ONE)).contains("FX"));
    }

    @Test
    void emptyMapGivesNoFxLine() {
        assertFalse(format(Map.of()).contains("FX"));
    }

    @Test
    void nullMapGivesNoFxLineAndNoException() {
        assertFalse(format(null).contains("FX"));
    }

    @Test
    void fxLineIsNotInPnl() {
        AccountSnapshot snap = new AccountSnapshot(
                new Portfolio(List.of(), new BigDecimal("300000"), Map.of(Ccy.USD, new BigDecimal("525")), NOW),
                List.of());
        assertFalse(new PaperStateFormatter().formatPnl(snap, BigDecimal.ZERO).contains("FX"));
    }
}
