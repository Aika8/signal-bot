package io.github.signalbot.file;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Kills the mutants of the file readers that survived the existing tests (SB-706, docs/backlog/reports/SB-706.md). */
class FileReadersMutationTest {

    private static final String FILE_NAME = "portfolio.yml";

    private static AccountFileLoader loader(Path dir, String yaml) throws Exception {
        Path file = dir.resolve(FILE_NAME);
        Files.writeString(file, yaml);
        return new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString()));
    }

    private static void assertSame(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> expected + " != " + actual);
    }

    // --- AccountFileLoader -----------------------------------------------------------------------------------

    @Test
    void sourceNameIsPortfolioFile(@TempDir Path dir) {
        AccountFileLoader loader = new AccountFileLoader(
                new PortfolioProperties(PortfolioSource.FILE, dir.resolve("absent.yml").toString()));
        SourceFailureException e = assertThrows(SourceFailureException.class, loader::load);
        assertEquals("portfolio-file", e.source());
    }

    @Test
    void fileWithOnlyAYamlNullFailsAsEmpty(@TempDir Path dir) throws Exception {
        AccountFileLoader loader = loader(dir, "~\n");
        SourceFailureException e = assertThrows(SourceFailureException.class, loader::load);
        assertEquals("portfolio-file", e.source());
        assertTrue(e.getMessage().contains("empty"), e.getMessage());
    }

    @Test
    void yamlNullFileFailsBothReadersAsASource(@TempDir Path dir) throws Exception {
        AccountFileLoader loader = loader(dir, "~\n");
        assertThrows(SourceFailureException.class, () -> new FilePortfolioReader(loader).read());
        assertThrows(SourceFailureException.class, () -> new FileCashReader(loader).read());
    }

    @Test
    void malformedYamlFailsWithTheParserErrorAsCauseAndTheFileInTheMessage(@TempDir Path dir) throws Exception {
        AccountFileLoader loader = loader(dir, "portfolio: [unclosed\n");
        SourceFailureException e = assertThrows(SourceFailureException.class, loader::load);
        assertEquals("portfolio-file", e.source());
        assertInstanceOf(JsonProcessingException.class, e.getCause());
        assertTrue(e.getMessage().contains(FILE_NAME), e.getMessage());
    }

    // --- FileCashReader --------------------------------------------------------------------------------------

    @Test
    void everyCashFieldIsReadFromItsOwnKey(@TempDir Path dir) throws Exception {
        AccountFileLoader loader = loader(dir, """
                cash:
                  - currency: USD
                    balance: 100
                    balanceKzt: 52500
                    reservedByOpenBuyOrders: 7
                """);
        List<CashBalance> cash = new FileCashReader(loader).read();
        assertEquals(1, cash.size());
        assertEquals(Ccy.USD, cash.get(0).currency());
        assertSame("100", cash.get(0).balance());
        assertSame("52500", cash.get(0).balanceKzt());
        assertSame("7", cash.get(0).reservedByOpenBuyOrders());
    }

    // --- FilePortfolioReader ---------------------------------------------------------------------------------

    @Test
    void missingTotalValueFailsTheSourceNamingTheField(@TempDir Path dir) throws Exception {
        AccountFileLoader loader = loader(dir, "portfolio:\n  positions: []\n");
        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> new FilePortfolioReader(loader).read());
        assertEquals("portfolio-file", e.source());
        assertTrue(e.getMessage().contains("totalValueKzt"), e.getMessage());
    }

    @Test
    void absentPositionsSectionIsNoPositions(@TempDir Path dir) throws Exception {
        AccountFileLoader loader = loader(dir, "portfolio:\n  totalValueKzt: 1000\n");
        Portfolio p = new FilePortfolioReader(loader).read();
        assertTrue(p.positions().isEmpty());
        assertSame("1000", p.totalValueKzt());
    }

    @Test
    void everyPositionFieldIsReadFromItsOwnKey(@TempDir Path dir) throws Exception {
        AccountFileLoader loader = loader(dir, """
                portfolio:
                  totalValueKzt: 1500000
                  positions:
                    - secCode: AAPL
                      isin: US0378331005
                      venue: US
                      quantity: 10
                      available: 6
                      avgEntryPrice: 150.00
                      lastPrice: 165.00
                      priceCurrency: USD
                      marketValueKzt: 866250
                      unrealizedPnl: 150.00
                      unrealizedPnlPct: 0.10
                      hasTakeProfit: true
                      hasStopLoss: false
                      openedAt: 2026-09-01T14:30:00Z
                """);
        Position pos = new FilePortfolioReader(loader).read().positions().get(0);
        assertEquals("US0378331005", pos.isin());
        assertSame("10", pos.quantity());
        assertSame("6", pos.available());
        assertSame("866250", pos.marketValueKzt());
        assertSame("150.00", pos.unrealizedPnl());
        assertSame("0.10", pos.unrealizedPnlPct());
        assertTrue(pos.hasTakeProfit());
        assertFalse(pos.hasStopLoss());
        assertEquals(Instant.parse("2026-09-01T14:30:00Z"), pos.openedAt());
    }
}
