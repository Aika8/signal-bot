package io.github.signalbot.edgar;

import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link Form4Parser} against synthetic Form 4 filings that are not a simple open-market purchase. */
class Form4ParserCasesTest {

    private static final String ACCESSION = "0001234567-26-000077";

    private final Form4Parser parser = new Form4Parser();

    private List<InsiderTransaction> parse(String fixture) throws IOException {
        try (InputStream in = Form4ParserCasesTest.class.getResourceAsStream("/edgar/" + fixture)) {
            assertNotNull(in, "fixture missing: " + fixture);
            return parser.parse(ACCESSION, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void saleWithOptionExerciseGivesOnlyTheNonDerivativeSale() throws IOException {
        List<InsiderTransaction> txs = parse("form4-sale-with-option-exercise.xml");

        assertEquals(1, txs.size());
        InsiderTransaction tx = txs.get(0);
        assertEquals("S", tx.transactionCode());
        assertEquals('D', tx.acquiredDisposed());
        assertEquals(0, new BigDecimal("2000").compareTo(tx.shares()));
        assertEquals(new BigDecimal("15.50"), tx.pricePerShare());
        assertEquals(0, new BigDecimal("4000").compareTo(tx.sharesOwnedAfter()));
        assertEquals(LocalDate.of(2026, 12, 3), tx.transactionDate());
        assertEquals(Set.of(InsiderRole.OFFICER), tx.roles());
        assertEquals("Chief Financial Officer", tx.officerTitle());
        assertTrue(tx.direct());
        assertFalse(tx.amendment());
    }

    @Test
    void amendmentIsParsedAndMarked() throws IOException {
        List<InsiderTransaction> txs = parse("form4a-amendment.xml");

        assertEquals(1, txs.size());
        InsiderTransaction tx = txs.get(0);
        assertTrue(tx.amendment());
        assertEquals("P", tx.transactionCode());
        assertEquals(0, new BigDecimal("1500").compareTo(tx.shares()));
        assertEquals(new BigDecimal("11.00"), tx.pricePerShare());
    }

    @Test
    void twoReportingOwnersGiveOneTransactionForTheFirstOwnerWithAllRolesMerged() throws IOException {
        List<InsiderTransaction> txs = parse("form4-two-owners.xml");

        assertEquals(1, txs.size());
        InsiderTransaction tx = txs.get(0);
        assertEquals("0001111111", tx.ownerCik());
        assertEquals("Roe Richard", tx.ownerName());
        assertEquals(Set.of(InsiderRole.DIRECTOR, InsiderRole.TEN_PERCENT_OWNER), tx.roles());
        assertNull(tx.officerTitle());
        assertEquals(0, new BigDecimal("50000").compareTo(tx.shares()));
        assertFalse(tx.direct());
    }

    @Test
    void priceGivenOnlyAsFootnoteReferenceIsNull() throws IOException {
        List<InsiderTransaction> txs = parse("form4-price-footnote.xml");

        assertEquals(1, txs.size());
        assertNull(txs.get(0).pricePerShare());
        assertEquals(0, new BigDecimal("3000").compareTo(txs.get(0).shares()));
    }

    @Test
    void indirectPurchaseIsNotDirectAndAHoldingWithoutTransactionIsSkipped() throws IOException {
        List<InsiderTransaction> txs = parse("form4-indirect-holding.xml");

        assertEquals(1, txs.size());
        InsiderTransaction tx = txs.get(0);
        assertFalse(tx.direct());
        assertEquals("P", tx.transactionCode());
        assertEquals(0, new BigDecimal("20800").compareTo(tx.sharesOwnedAfter()));
    }

    @Test
    void filingWithOnlyHoldingsAndDerivativesGivesNoTransactions() throws IOException {
        assertEquals(List.of(), parse("form4-no-transactions.xml"));
    }
}
