package io.github.signalbot.file;

import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A position with a missing or unknown venue / priceCurrency is a malformed source (D-001), not a raw NPE/IAE. */
class FilePortfolioReaderEnumFieldsTest {

    private static String yaml(String venueLine, String currencyLine) {
        return """
                portfolio:
                  totalValueKzt: 1500000
                  asOf: 2026-10-23T10:00:00Z
                  fxRates:
                    USD: 525.0
                  positions:
                    - secCode: AAPL
                      isin: US0378331005
                %s
                      quantity: 10
                      available: 10
                      avgEntryPrice: 150.00
                      lastPrice: 165.00
                %s
                      marketValueKzt: 866250
                      unrealizedPnl: 150.00
                      unrealizedPnlPct: 0.10
                      hasTakeProfit: false
                      hasStopLoss: false
                      openedAt: 2026-09-01T14:30:00Z
                """.formatted(venueLine, currencyLine);
    }

    private static FilePortfolioReader reader(Path dir, String content) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, content);
        return new FilePortfolioReader(
                new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString())));
    }

    private static void assertFails(FilePortfolioReader reader, String field) {
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains(field), e.getMessage());
        assertTrue(e.getMessage().contains("AAPL"), e.getMessage());
    }

    @Test
    void missingVenueFailsTheSource(@TempDir Path dir) throws Exception {
        assertFails(reader(dir, yaml("", "      priceCurrency: USD")), "venue");
    }

    @Test
    void unknownVenueFailsTheSource(@TempDir Path dir) throws Exception {
        assertFails(reader(dir, yaml("      venue: LSE", "      priceCurrency: USD")), "venue");
    }

    @Test
    void missingPriceCurrencyFailsTheSource(@TempDir Path dir) throws Exception {
        assertFails(reader(dir, yaml("      venue: US", "")), "priceCurrency");
    }

    @Test
    void unknownPriceCurrencyFailsTheSource(@TempDir Path dir) throws Exception {
        assertFails(reader(dir, yaml("      venue: US", "      priceCurrency: GBP")), "priceCurrency");
    }

    @Test
    void validVenueAndCurrencyAreRead(@TempDir Path dir) throws Exception {
        Portfolio p = reader(dir, yaml("      venue: US", "      priceCurrency: USD")).read();
        assertEquals(Venue.US, p.positions().get(0).venue());
        assertEquals(Ccy.USD, p.positions().get(0).priceCurrency());
    }
}
