package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountSnapshot;
import io.github.signalbot.domain.model.Portfolio;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** AUTO-20261204-3: /pnl shows the tax accrued so far, which cash does not reflect. */
class PaperStateFormatterTaxTest {

    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");
    private static final BigDecimal REALIZED = new BigDecimal("1200.5");

    private final PaperStateFormatter formatter = new PaperStateFormatter();

    private static AccountSnapshot snapshot() {
        return new AccountSnapshot(new Portfolio(List.of(), new BigDecimal("1000000"), Map.of(), NOW), List.of());
    }

    @Test
    void taxLineFollowsRealizedToday() {
        String text = formatter.formatPnl(snapshot(), REALIZED, new BigDecimal("5250.0000"));

        assertEquals("Paper P&L\n"
                + "Total: 1000000.00 KZT\n"
                + "Realized today: 1200.50 KZT (Almaty day; before fees and tax)\n"
                + "Tax accrued (all time, not taken from cash): 5250.00 KZT\n"
                + "Open positions: 0", text);
    }

    @Test
    void zeroTaxIsShownAsZero() {
        String text = formatter.formatPnl(snapshot(), REALIZED, BigDecimal.ZERO);

        assertEquals(1, text.lines()
                .filter("Tax accrued (all time, not taken from cash): 0.00 KZT"::equals).count());
    }

    @Test
    void nullTaxOmitsTheLine() {
        String text = formatter.formatPnl(snapshot(), REALIZED, null);

        assertFalse(text.contains("Tax accrued"));
        assertEquals(formatter.formatPnl(snapshot(), REALIZED), text);
    }
}
