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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An fxRates key that is not a Ccy in the hand-edited file is a malformed source (D-001), not a raw IAE. */
class FilePortfolioReaderFxRatesTest {

    private static String yaml(String fxKey) {
        return """
                portfolio:
                  totalValueKzt: 1500000
                  asOf: 2026-10-23T10:00:00Z
                  fxRates:
                    %s: 525.0
                  positions: []
                """.formatted(fxKey);
    }

    private static FilePortfolioReader reader(Path dir, String content) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, content);
        return new FilePortfolioReader(
                new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString())));
    }

    @Test
    void unknownCurrencyKeyFailsTheSource(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = reader(dir, yaml("GBP"));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("fxRates"), e.getMessage());
        assertTrue(e.getMessage().contains("GBP"), e.getMessage());
    }

    @Test
    void lowercaseCurrencyKeyFailsTheSource(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = reader(dir, yaml("usd"));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertTrue(e.getMessage().contains("fxRates"), e.getMessage());
        assertTrue(e.getMessage().contains("usd"), e.getMessage());
    }

    @Test
    void knownCurrencyKeyIsRead(@TempDir Path dir) throws Exception {
        Portfolio p = reader(dir, yaml("USD")).read();
        assertEquals(0, new BigDecimal("525.0").compareTo(p.fxRates().get(Ccy.USD)));
    }
}
