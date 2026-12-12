package io.github.signalbot.file;

import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A position without a symbol or a positive quantity, or a symbol listed twice, is a malformed source (D-001):
 * consumers find a position by symbol with findFirst and size exits from its quantity.
 */
class FilePortfolioReaderIdentityTest {

    private static final String HEADER = """
            portfolio:
              totalValueKzt: 1500000
              asOf: 2026-10-23T10:00:00Z
              fxRates:
                USD: 525.0
              positions:
            """;

    private static String position(String secCodeLine, String quantityLine) {
        StringBuilder sb = new StringBuilder();
        sb.append("    - isin: US0378331005\n");
        if (secCodeLine != null) {
            sb.append("      ").append(secCodeLine).append('\n');
        }
        sb.append("      venue: US\n");
        if (quantityLine != null) {
            sb.append("      ").append(quantityLine).append('\n');
        }
        sb.append("""
                      available: 10
                      avgEntryPrice: 150.00
                      lastPrice: 165.00
                      priceCurrency: USD
                      marketValueKzt: 866250
                      unrealizedPnl: 150.00
                      unrealizedPnlPct: 0.10
                      hasTakeProfit: false
                      hasStopLoss: false
                      openedAt: 2026-09-01T14:30:00Z
                """);
        return sb.toString();
    }

    private static FilePortfolioReader reader(Path dir, String yaml) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, yaml);
        return new FilePortfolioReader(
                new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString())));
    }

    private static SourceFailureException failure(Path dir, String yaml) throws Exception {
        FilePortfolioReader reader = reader(dir, yaml);
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        return e;
    }

    @Test
    void missingSecCodeFailsTheSourceNamingFieldAndIndex(@TempDir Path dir) throws Exception {
        String yaml = HEADER + position("secCode: MSFT", "quantity: 5") + position(null, "quantity: 10");

        SourceFailureException e = failure(dir, yaml);

        assertTrue(e.getMessage().contains("secCode"), e.getMessage());
        assertTrue(e.getMessage().contains("1"), e.getMessage());
    }

    @Test
    void blankSecCodeFailsTheSource(@TempDir Path dir) throws Exception {
        String yaml = HEADER + position("secCode: '  '", "quantity: 10");

        SourceFailureException e = failure(dir, yaml);

        assertTrue(e.getMessage().contains("secCode"), e.getMessage());
        assertTrue(e.getMessage().contains("0"), e.getMessage());
    }

    @Test
    void missingQuantityFailsTheSource(@TempDir Path dir) throws Exception {
        SourceFailureException e = failure(dir, HEADER + position("secCode: AAPL", null));

        assertTrue(e.getMessage().contains("quantity"), e.getMessage());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
    }

    @Test
    void zeroQuantityFailsTheSource(@TempDir Path dir) throws Exception {
        SourceFailureException e = failure(dir, HEADER + position("secCode: AAPL", "quantity: 0"));

        assertTrue(e.getMessage().contains("quantity"), e.getMessage());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
    }

    @Test
    void negativeQuantityFailsTheSource(@TempDir Path dir) throws Exception {
        SourceFailureException e = failure(dir, HEADER + position("secCode: AAPL", "quantity: -3"));

        assertTrue(e.getMessage().contains("quantity"), e.getMessage());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
    }

    @Test
    void duplicateSecCodeFailsTheSource(@TempDir Path dir) throws Exception {
        String yaml = HEADER + position("secCode: AAPL", "quantity: 10") + position("secCode: AAPL", "quantity: 4");

        SourceFailureException e = failure(dir, yaml);

        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
        assertTrue(e.getMessage().contains("twice"), e.getMessage());
    }

    @Test
    void validDistinctPositionsReadAsBefore(@TempDir Path dir) throws Exception {
        String yaml = HEADER + position("secCode: AAPL", "quantity: 10") + position("secCode: MSFT", "quantity: 0.5");

        Portfolio portfolio = reader(dir, yaml).read();

        assertEquals(2, portfolio.positions().size());
        assertEquals("AAPL", portfolio.positions().get(0).secCode());
        assertEquals(0, new BigDecimal("0.5").compareTo(portfolio.positions().get(1).quantity()));
    }
}
