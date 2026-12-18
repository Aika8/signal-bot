package io.github.signalbot.file;

import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A cash entry without a balance is a malformed source (D-001), not 0 KZT of cash. */
class FileCashReaderMissingBalanceTest {

    private static AccountFileLoader loader(Path dir, String content) throws Exception {
        Path file = dir.resolve("portfolio.yml");
        Files.writeString(file, content);
        return new AccountFileLoader(new PortfolioProperties(PortfolioSource.FILE, file.toString()));
    }

    @Test
    void entryWithoutBalanceFailsTheSourceNamingIndexAndField(@TempDir Path dir) throws Exception {
        String yaml = """
                portfolio:
                  totalValueKzt: 0
                  positions: []
                cash:
                  - currency: KZT
                    balance: 300000
                    balanceKzt: 300000
                  - currency: USD
                    balanceKzt: 60000
                    reservedByOpenBuyOrders: 0
                """;
        FileCashReader reader = new FileCashReader(loader(dir, yaml));

        SourceFailureException e = assertThrows(SourceFailureException.class, reader::read);

        assertEquals(AccountFileLoader.SOURCE, e.source());
        assertTrue(e.getMessage().contains("balance"), e.getMessage());
        assertTrue(e.getMessage().contains("index 1"), e.getMessage());
    }

    @Test
    void entryWithBalanceButWithoutOptionalFieldsReadsAsBefore(@TempDir Path dir) throws Exception {
        String yaml = """
                portfolio:
                  totalValueKzt: 0
                  positions: []
                cash:
                  - currency: USD
                    balance: 100
                """;

        List<CashBalance> cash = new FileCashReader(loader(dir, yaml)).read();

        assertEquals(1, cash.size());
        assertEquals(Ccy.USD, cash.get(0).currency());
        assertEquals(0, new BigDecimal("100").compareTo(cash.get(0).balance()));
        assertNull(cash.get(0).balanceKzt());
        assertNull(cash.get(0).reservedByOpenBuyOrders());
    }
}
