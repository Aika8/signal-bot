package io.github.signalbot.application.insider;

import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InsiderContextLineTest {

    private static final String ISSUER = "0000320193";
    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);

    private static InsiderTransaction tx(String accession, String issuer, String owner, LocalDate date, String code,
                                         String shares, String price, boolean amendment) {
        return new InsiderTransaction(accession, issuer, "AAPL", owner, "Owner " + owner,
                Set.of(InsiderRole.DIRECTOR), null, date, code, new BigDecimal(shares),
                price == null ? null : new BigDecimal(price), 'A', new BigDecimal("5000"), true, amendment);
    }

    private static InsiderTransaction buy(String accession, String owner, LocalDate date, String shares,
                                          String price) {
        return tx(accession, ISSUER, owner, date, "P", shares, price, false);
    }

    private static Map<String, LocalDate> filed(Object... accessionAndDate) {
        Map<String, LocalDate> m = new HashMap<>();
        for (int i = 0; i < accessionAndDate.length; i += 2) {
            m.put((String) accessionAndDate[i], (LocalDate) accessionAndDate[i + 1]);
        }
        return m;
    }

    @Test
    void noTransactionsSayNoneFiled() {
        assertEquals("Insider buys (SEC Form 4, last 30 days): none filed",
                InsiderContextLine.render(List.of(), Map.of()));
    }

    @Test
    void transactionsWithoutAPurchaseSayNoneFiledAndNeedNoFilingDates() {
        List<InsiderTransaction> txs = List.of(
                tx("acc-1", ISSUER, "A", D1, "S", "100", "10", false),
                tx("acc-2", ISSUER, "B", D1, "G", "100", null, false),
                tx("acc-3", ISSUER, "C", D1, "A", "100", "0", false));

        assertEquals("Insider buys (SEC Form 4, last 30 days): none filed",
                InsiderContextLine.render(txs, Map.of()));
    }

    @Test
    void purchasesGiveOwnersTotalLastDatesAndTheNote() {
        List<InsiderTransaction> txs = List.of(
                buy("acc-1", "A", D1, "1000", "500.00"),            // 500,000
                buy("acc-2", "B", D1.plusDays(2), "1000", "600.25"), // 600,250
                buy("acc-3", "A", D1.plusDays(1), "100", "1347.50"), // 134,750 -> 1,235,000 in all
                tx("acc-4", ISSUER, "C", D1.plusDays(5), "S", "10", "1", false));

        String line = InsiderContextLine.render(txs, filed(
                "acc-1", D1.plusDays(4), "acc-2", D1.plusDays(3), "acc-3", D1.plusDays(2), "acc-4", D1.plusDays(9)));

        assertEquals("Insider buys (SEC Form 4, last 30 days): 2 owners, total $1,235,000, "
                + "last transaction 2026-12-03, last filed 2026-12-05 (context only, not a signal)", line);
    }

    @Test
    void oneOwnerIsSingular() {
        String line = InsiderContextLine.render(List.of(buy("acc-1", "A", D1, "10", "100")),
                filed("acc-1", D1.plusDays(1)));

        assertEquals("Insider buys (SEC Form 4, last 30 days): 1 owner, total $1,000, "
                + "last transaction 2026-12-01, last filed 2026-12-02 (context only, not a signal)", line);
    }

    @Test
    void theTotalIsRoundedHalfUpToWholeThousands() {
        assertEquals("$2,000", totalOf("1500"));
        assertEquals("$1,000", totalOf("1499.99"));
        assertEquals("$0", totalOf("499.99"));
        assertEquals("$12,345,000", totalOf("12345499"));
    }

    private static String totalOf(String usd) {
        String line = InsiderContextLine.render(List.of(buy("acc-1", "A", D1, "1", usd)), filed("acc-1", D1));
        return line.substring(line.indexOf("total ") + "total ".length(), line.indexOf(", last transaction"));
    }

    @Test
    void anAmendmentReplacesItsOriginalAndItsFilingDateCounts() {
        List<InsiderTransaction> txs = List.of(
                buy("acc-orig", "A", D1, "100", "10"),
                tx("acc-amend", ISSUER, "A", D1, "P", "100", "20", true));

        String line = InsiderContextLine.render(txs, filed("acc-amend", D1.plusDays(6)));

        assertEquals("Insider buys (SEC Form 4, last 30 days): 1 owner, total $2,000, "
                + "last transaction 2026-12-01, last filed 2026-12-07 (context only, not a signal)", line);
    }

    @Test
    void aPurchaseWithoutAFilingDateIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> InsiderContextLine.render(List.of(buy("acc-1", "A", D1, "1", "1")), Map.of()));
        assertEquals("no filing date for accession acc-1", e.getMessage());
    }

    @Test
    void transactionsOfTwoIssuersAreRefused() {
        List<InsiderTransaction> txs = List.of(
                buy("acc-1", "A", D1, "1", "1"),
                tx("acc-2", "0000000002", "B", D1, "S", "1", "1", false));

        assertThrows(IllegalArgumentException.class,
                () -> InsiderContextLine.render(txs, filed("acc-1", D1, "acc-2", D1)));
    }

    @Test
    void nullArgumentsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> InsiderContextLine.render(null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> InsiderContextLine.render(List.of(), null));
        assertThrows(IllegalArgumentException.class,
                () -> InsiderContextLine.render(Arrays.asList((InsiderTransaction) null), Map.of()));
    }
}
