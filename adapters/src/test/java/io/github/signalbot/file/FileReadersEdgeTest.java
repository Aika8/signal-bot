package io.github.signalbot.file;

import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SB-224: what an unknown venue ("LSE") or currency ("GBP") in the hand-edited YAML produces, in the portfolio and in
 * the cash section, plus fxRates and a missing {@code asOf}. Pins the current behaviour; see
 * {@code docs/backlog/reports/SB-224.md}.
 */
class FileReadersEdgeTest {

    private static String portfolio(String asOfLine, String fxBlock, String venue, String priceCurrency) {
        return """
                portfolio:
                  totalValueKzt: 1500000
                %s
                %s
                  positions:
                    - secCode: VOD
                      isin: GB00BH4HKS39
                      venue: %s
                      quantity: 10
                      available: 10
                      avgEntryPrice: 1.00
                      lastPrice: 1.10
                      priceCurrency: %s
                      marketValueKzt: 5000
                      unrealizedPnl: 1.00
                      unrealizedPnlPct: 0.10
                      hasTakeProfit: false
                      hasStopLoss: false
                      openedAt: 2026-09-01T14:30:00Z
                cash:
                  - currency: KZT
                    balance: 300000
                    balanceKzt: 300000
                    reservedByOpenBuyOrders: 0
                """.formatted(asOfLine, fxBlock, venue, priceCurrency);
    }

    private static final String AS_OF = "  asOf: 2026-10-23T10:00:00Z";
    private static final String FX_USD = "  fxRates:\n    USD: 525.0";

    private static String cash(String currencyLine) {
        return """
                portfolio:
                  totalValueKzt: 0
                  positions: []
                cash:
                  - %s
                    balance: 100
                    balanceKzt: 60000
                    reservedByOpenBuyOrders: 0
                """.formatted(currencyLine);
    }

    private static AccountFileLoader loader(Path dir, String content) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, content);
        return new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString()));
    }

    // --- portfolio: venue / priceCurrency -------------------------------------------------------------------

    @Test
    void positionVenueLseIsASourceFailure(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = new FilePortfolioReader(loader(dir, portfolio(AS_OF, FX_USD, "LSE", "USD")));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("venue"), e.getMessage());
        assertTrue(e.getMessage().contains("VOD"), e.getMessage());
    }

    @Test
    void positionPriceCurrencyGbpIsASourceFailure(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = new FilePortfolioReader(loader(dir, portfolio(AS_OF, FX_USD, "US", "GBP")));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("priceCurrency"), e.getMessage());
    }

    @Test
    void lowercaseVenueIsASourceFailure(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = new FilePortfolioReader(loader(dir, portfolio(AS_OF, FX_USD, "us", "USD")));
        assertThrows(SourceFailureException.class, reader::read);
    }

    // --- cash: currency (pinned as it is: NOT a SourceFailureException, see the report) ---------------------

    @Test
    void cashCurrencyGbpEscapesAsBareIllegalArgumentException(@TempDir Path dir) throws Exception {
        FileCashReader reader = new FileCashReader(loader(dir, cash("currency: GBP")));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("cash[].currency"), e.getMessage());
        assertTrue(e.getMessage().contains("GBP"), e.getMessage());
    }

    @Test
    void cashCurrencyMissingEscapesAsBareNullPointerException(@TempDir Path dir) throws Exception {
        FileCashReader reader = new FileCashReader(loader(dir, cash("balanceUsd: 1")));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("cash[].currency"), e.getMessage());
    }

    @Test
    void knownCashCurrencyIsRead(@TempDir Path dir) throws Exception {
        var cash = new FileCashReader(loader(dir, cash("currency: USD"))).read();
        assertEquals(Ccy.USD, cash.get(0).currency());
        assertEquals(0, new BigDecimal("100").compareTo(cash.get(0).balance()));
    }

    // --- fxRates ---------------------------------------------------------------------------------------------

    @Test
    void fxRatesKeyGbpIsASourceFailure(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = new FilePortfolioReader(
                loader(dir, portfolio(AS_OF, "  fxRates:\n    GBP: 690.0", "US", "USD")));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("GBP"), e.getMessage());
    }

    @Test
    void absentFxRatesIsAnEmptyMap(@TempDir Path dir) throws Exception {
        Portfolio p = new FilePortfolioReader(loader(dir, portfolio(AS_OF, "", "US", "USD"))).read();
        assertTrue(p.fxRates().isEmpty());
    }

    @Test
    void fxRatesAreReadAsGiven(@TempDir Path dir) throws Exception {
        Portfolio p = new FilePortfolioReader(
                loader(dir, portfolio(AS_OF, "  fxRates:\n    USD: 525.0\n    EUR: 570.5", "US", "USD"))).read();
        assertEquals(2, p.fxRates().size());
        assertEquals(0, new BigDecimal("525.0").compareTo(p.fxRates().get(Ccy.USD)));
        assertEquals(0, new BigDecimal("570.5").compareTo(p.fxRates().get(Ccy.EUR)));
    }

    // --- asOf ------------------------------------------------------------------------------------------------

    @Test
    void asOfIsReadAsGiven(@TempDir Path dir) throws Exception {
        Portfolio p = new FilePortfolioReader(loader(dir, portfolio(AS_OF, FX_USD, "US", "USD"))).read();
        assertEquals(Instant.parse("2026-10-23T10:00:00Z"), p.asOf());
    }

    @Test
    void missingAsOfBecomesTheReadTime(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = new FilePortfolioReader(loader(dir, portfolio("", FX_USD, "US", "USD")));
        Instant before = Instant.now();
        Portfolio p = reader.read();
        Instant after = Instant.now();
        assertFalse(p.asOf().isBefore(before), p.asOf() + " before " + before);
        assertFalse(p.asOf().isAfter(after), p.asOf() + " after " + after);
    }
}
