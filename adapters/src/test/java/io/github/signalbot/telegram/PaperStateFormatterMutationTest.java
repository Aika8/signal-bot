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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kills the mutants of {@link PaperStateFormatter} that the other formatter tests let survive (SB-708, report in
 * {@code docs/backlog/reports/SB-708.md}). Deliberately does not pin the {@code Positions:} header or the end of the
 * {@code Realized today} line: queued tasks change both.
 */
class PaperStateFormatterMutationTest {

    private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");

    private final PaperStateFormatter formatter = new PaperStateFormatter();

    private static Position position(String secCode, String quantity, String available, String pnlPct) {
        return new Position(secCode, null, Venue.US,
                new BigDecimal(quantity), new BigDecimal(available), new BigDecimal("100"), new BigDecimal("110"),
                Ccy.USD, new BigDecimal("1000"), new BigDecimal("10"), new BigDecimal(pnlPct),
                false, false, NOW);
    }

    private static AccountSnapshot snapshot(List<Position> positions) {
        return new AccountSnapshot(new Portfolio(positions, new BigDecimal("5000"), Map.of(), NOW),
                List.of(new CashBalance(Ccy.KZT, new BigDecimal("3000"), new BigDecimal("3000"), BigDecimal.ZERO)));
    }

    private static String line(String text, String secCode) {
        return text.lines().filter(l -> l.startsWith("- " + secCode + " ")).findFirst().orElseThrow();
    }

    @Test
    void portfolioMessageStartsWithItsTitleThenTotal() {
        assertThat(formatter.format(snapshot(List.of()))).startsWith("Paper portfolio\nTotal: 5000.00 KZT\n");
    }

    @Test
    void pnlMessageStartsWithItsTitleThenTotal() {
        assertThat(formatter.formatPnl(snapshot(List.of()), BigDecimal.ONE)).startsWith("Paper P&L\nTotal: 5000.00 KZT\n");
    }

    @Test
    void quantityShownIsTheTotalHeldNotTheAvailablePart() {
        String text = formatter.format(snapshot(List.of(position("AAPL", "5", "2", "0.10"))));

        assertThat(line(text, "AAPL")).startsWith("- AAPL x5 @ 100 -> 110 USD");
    }

    @Test
    void percentRoundsHalfUp() {
        String up = formatter.format(snapshot(List.of(position("AAPL", "1", "1", "0.12345"))));
        String down = formatter.format(snapshot(List.of(position("MSFT", "1", "1", "-0.12345"))));

        assertThat(line(up, "AAPL")).contains("(12.35%)");
        assertThat(line(down, "MSFT")).contains("(-12.35%)");
    }

    @Test
    void everyPositionGetsItsOwnLineInOrder() {
        String text = formatter.format(snapshot(List.of(
                position("AAPL", "1", "1", "0.10"), position("MSFT", "2", "2", "0.10"))));

        assertThat(text.indexOf("- AAPL x1 ")).isNotNegative();
        assertThat(text.indexOf("- MSFT x2 ")).isGreaterThan(text.indexOf("- AAPL x1 "));
    }

    @Test
    void pnlCountsEveryOpenPosition() {
        String text = formatter.formatPnl(snapshot(List.of(
                position("AAPL", "1", "1", "0.10"), position("MSFT", "2", "2", "0.10"))), BigDecimal.ZERO);

        assertThat(text).endsWith("Open positions: 2");
    }
}
