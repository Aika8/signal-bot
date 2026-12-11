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
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A position whose price, value or percent is unknown shows "n/a" on its line, never 0 (D-001). */
class PaperStateFormatterUnknownTest {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    private final PaperStateFormatter formatter = new PaperStateFormatter();

    private static Position aapl(BigDecimal last, BigDecimal marketValueKzt, BigDecimal pnlPct) {
        return new Position("AAPL", null, Venue.US,
                new BigDecimal("3"), new BigDecimal("3"), new BigDecimal("190"), last,
                Ccy.USD, marketValueKzt, null, pnlPct, false, false, NOW);
    }

    private static String positionLine(Position p) {
        AccountSnapshot snap = new AccountSnapshot(
                new Portfolio(List.of(p), new BigDecimal("1000"), Map.of(), NOW),
                List.of(new CashBalance(Ccy.KZT, new BigDecimal("5"), new BigDecimal("5"), BigDecimal.ZERO)));
        return new PaperStateFormatter().format(snap).lines()
                .filter(l -> l.startsWith("- AAPL")).findFirst().orElseThrow();
    }

    @Test
    void allUnknownShowsNa() {
        assertEquals("- AAPL x3 @ 190 -> n/a USD (n/a) = n/a KZT", positionLine(aapl(null, null, null)));
    }

    @Test
    void onlyPercentUnknownShowsNaForPercentOnly() {
        Position p = aapl(new BigDecimal("200.50"), new BigDecimal("315787.50"), null);

        assertEquals("- AAPL x3 @ 190 -> 200.5 USD (n/a) = 315787.50 KZT", positionLine(p));
    }

    @Test
    void everythingPresentFormatsAsBefore() {
        Position p = aapl(new BigDecimal("200.50"), new BigDecimal("315787.50"), new BigDecimal("0.05526"));

        assertEquals("- AAPL x3 @ 190 -> 200.5 USD (5.53%) = 315787.50 KZT", positionLine(p));
    }

    @Test
    void totalAndCashLinesKeepTheirFormatting() {
        AccountSnapshot snap = new AccountSnapshot(
                new Portfolio(List.of(aapl(null, null, null)), new BigDecimal("1000"), Map.of(), NOW),
                List.of(new CashBalance(Ccy.KZT, new BigDecimal("5"), new BigDecimal("5"), BigDecimal.ZERO)));

        String text = formatter.format(snap);

        assertTrue(text.contains("Total: 1000.00 KZT\n"), text);
        assertTrue(text.contains("- KZT: 5.00 (5.00 KZT)\n"), text);
    }
}
