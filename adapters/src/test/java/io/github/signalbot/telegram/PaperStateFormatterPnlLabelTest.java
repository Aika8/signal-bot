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

import static org.assertj.core.api.Assertions.assertThat;

/** AUTO-20261201-14: the /pnl "Realized today" line names its day and that it is gross of fees and tax. */
class PaperStateFormatterPnlLabelTest {

    private static final Instant NOW = Instant.parse("2026-12-20T07:00:00Z");

    private final PaperStateFormatter formatter = new PaperStateFormatter();

    private static AccountSnapshot snapshot() {
        return new AccountSnapshot(new Portfolio(List.of(), new BigDecimal("5000"), Map.of(), NOW),
                List.of(new CashBalance(Ccy.KZT, new BigDecimal("3000"), new BigDecimal("3000"), BigDecimal.ZERO)));
    }

    private static String realizedLine(String text) {
        return text.lines().filter(l -> l.startsWith("Realized today: ")).findFirst().orElseThrow();
    }

    @Test
    void realizedLineCarriesDayAndGrossNoteOnTheSameLine() {
        String text = formatter.formatPnl(snapshot(), new BigDecimal("1234.5"));

        assertThat(realizedLine(text)).isEqualTo("Realized today: 1234.50 KZT (Almaty day; before fees and tax)");
    }

    @Test
    void amountFormattingIsUnchangedForNegativeValues() {
        String text = formatter.formatPnl(snapshot(), new BigDecimal("-1500.005"));

        assertThat(realizedLine(text)).startsWith("Realized today: -1500.01 KZT (");
    }

    @Test
    void otherLinesKeepTheirOrder() {
        String text = formatter.formatPnl(snapshot(), BigDecimal.ZERO);

        assertThat(text.lines().toList()).containsExactly(
                "Paper P&L",
                "Total: 5000.00 KZT",
                "Realized today: 0.00 KZT (Almaty day; before fees and tax)",
                "Open positions: 0");
    }
}
