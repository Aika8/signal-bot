package io.github.signalbot.file;

import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AUTO-20261212-10: an unknown or missing cash currency is a source failure (D-001), not a raw IAE/NPE. */
class FileCashReaderCurrencyTest {

    private static FileCashReader reader(Path dir, String currencyLine) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, """
                portfolio:
                  totalValueKzt: 0
                  positions: []
                cash:
                  - %s
                    balance: 100
                    balanceKzt: 60000
                    reservedByOpenBuyOrders: 0
                """.formatted(currencyLine));
        return new FileCashReader(new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString())));
    }

    @Test
    void unknownCurrencyIsASourceFailureNamingTheField(@TempDir Path dir) throws Exception {
        SourceFailureException e = assertThrows(SourceFailureException.class, reader(dir, "currency: GBP")::read);
        assertEquals("portfolio-file", e.source());
        assertTrue(e.getMessage().contains("cash[].currency"), e.getMessage());
        assertTrue(e.getMessage().contains("GBP"), e.getMessage());
    }

    @Test
    void lowercaseCurrencyIsASourceFailure(@TempDir Path dir) throws Exception {
        SourceFailureException e = assertThrows(SourceFailureException.class, reader(dir, "currency: usd")::read);
        assertEquals("portfolio-file", e.source());
    }

    @Test
    void missingCurrencyIsASourceFailureNamingTheField(@TempDir Path dir) throws Exception {
        SourceFailureException e = assertThrows(SourceFailureException.class, reader(dir, "balanceUsd: 1")::read);
        assertEquals("portfolio-file", e.source());
        assertTrue(e.getMessage().contains("cash[].currency"), e.getMessage());
    }

    @Test
    void knownCurrencyIsStillRead(@TempDir Path dir) throws Exception {
        assertEquals(Ccy.KZT, reader(dir, "currency: KZT").read().get(0).currency());
    }
}
