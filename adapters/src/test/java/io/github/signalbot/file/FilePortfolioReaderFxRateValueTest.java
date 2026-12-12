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

/** An fxRates entry with no value in the hand-edited file is a malformed source (D-001), not a raw NPE. */
class FilePortfolioReaderFxRateValueTest {

    private static String yaml(String fxRates) {
        return """
                portfolio:
                  totalValueKzt: 1500000
                  asOf: 2026-10-23T10:00:00Z
                  fxRates:
                %s
                  positions: []
                """.formatted(fxRates);
    }

    private static FilePortfolioReader reader(Path dir, String content) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, content);
        return new FilePortfolioReader(
                new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString())));
    }

    @Test
    void emptyRateValueFailsTheSource(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = reader(dir, yaml("    USD:"));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("fxRates"), e.getMessage());
        assertTrue(e.getMessage().contains("USD"), e.getMessage());
    }

    @Test
    void emptyRateValueNextToAValidOneFailsTheSource(@TempDir Path dir) throws Exception {
        FilePortfolioReader reader = reader(dir, yaml("    USD: 525.0\n    EUR:"));
        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);
        assertTrue(e.getMessage().contains("fxRates"), e.getMessage());
        assertTrue(e.getMessage().contains("EUR"), e.getMessage());
    }

    @Test
    void presentRatesAreRead(@TempDir Path dir) throws Exception {
        Portfolio p = reader(dir, yaml("    USD: 525.0")).read();
        assertEquals(0, new BigDecimal("525.0").compareTo(p.fxRates().get(Ccy.USD)));
    }
}
