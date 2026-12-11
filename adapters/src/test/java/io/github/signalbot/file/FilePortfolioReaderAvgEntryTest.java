package io.github.signalbot.file;

import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A position without avgEntryPrice is a malformed source (D-001), not a null passed on to risk checks. */
class FilePortfolioReaderAvgEntryTest {

    private static final String YAML_WITHOUT_AVG_ENTRY = """
            portfolio:
              totalValueKzt: 1500000
              asOf: 2026-10-23T10:00:00Z
              fxRates:
                USD: 525.0
              positions:
                - secCode: AAPL
                  isin: US0378331005
                  venue: US
                  quantity: 10
                  available: 10
                  lastPrice: 165.00
                  priceCurrency: USD
                  marketValueKzt: 866250
                  unrealizedPnl: 150.00
                  unrealizedPnlPct: 0.10
                  hasTakeProfit: false
                  hasStopLoss: false
                  openedAt: 2026-09-01T14:30:00Z
            """;

    @Test
    void positionWithoutAvgEntryPriceFailsTheSource(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, YAML_WITHOUT_AVG_ENTRY);
        AccountFileLoader loader = new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString()));

        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> new FilePortfolioReader(loader).read());

        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("avgEntryPrice"), e.getMessage());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
    }
}
