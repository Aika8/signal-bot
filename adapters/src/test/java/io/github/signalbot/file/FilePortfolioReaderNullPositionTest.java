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

/** An empty item in portfolio.positions is a malformed source (D-001), not a raw NullPointerException. */
class FilePortfolioReaderNullPositionTest {

    private static final String YAML_WITH_EMPTY_POSITION = """
            portfolio:
              totalValueKzt: 1500000
              asOf: 2026-10-23T10:00:00Z
              fxRates:
                USD: 525.0
              positions:
                -
            """;

    @Test
    void emptyPositionsEntryFailsTheSource(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, YAML_WITH_EMPTY_POSITION);
        AccountFileLoader loader = new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString()));

        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> new FilePortfolioReader(loader).read());

        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("positions[]"), e.getMessage());
    }
}
