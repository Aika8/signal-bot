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

/** A cash balance whose amount or KZT value is unknown shows "n/a" on its line, never 0 (D-001). */
class PaperStateFormatterUnknownCashTest {

    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

    private static String cashLine(CashBalance cash) {
        AccountSnapshot snap = new AccountSnapshot(
                new Portfolio(List.of(), new BigDecimal("1000"), Map.of(), NOW), List.of(cash));
        return new PaperStateFormatter().format(snap).lines()
                .filter(l -> l.startsWith("- " + cash.currency()))
                .findFirst().orElseThrow();
    }

    @Test
    void unknownKztValueShowsNa() {
        assertEquals("- USD: 500.00 (n/a KZT)",
                cashLine(new CashBalance(Ccy.USD, new BigDecimal("500"), null, BigDecimal.ZERO)));
    }

    @Test
    void unknownBalanceShowsNa() {
        assertEquals("- USD: n/a (252500.00 KZT)",
                cashLine(new CashBalance(Ccy.USD, null, new BigDecimal("252500"), BigDecimal.ZERO)));
    }

    @Test
    void bothUnknownShowNa() {
        assertEquals("- USD: n/a (n/a KZT)",
                cashLine(new CashBalance(Ccy.USD, null, null, BigDecimal.ZERO)));
    }

    @Test
    void bothKnownFormatAsBefore() {
        assertEquals("- USD: 500.00 (252500.00 KZT)",
                cashLine(new CashBalance(Ccy.USD, new BigDecimal("500"), new BigDecimal("252500"), BigDecimal.ZERO)));
    }

    @Test
    void zeroIsStillZeroNotNa() {
        assertEquals("- KZT: 0.00 (0.00 KZT)",
                cashLine(new CashBalance(Ccy.KZT, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));
    }
}
