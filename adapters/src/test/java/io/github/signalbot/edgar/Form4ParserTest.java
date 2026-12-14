package io.github.signalbot.edgar;

import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import io.github.signalbot.domain.port.SourceFailureException;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link Form4Parser} against a synthetic Form 4 ({@code edgar/form4-one-purchase.xml}). */
class Form4ParserTest {

    private static final String ACCESSION = "0001234567-26-000042";

    private final Form4Parser parser = new Form4Parser();

    private static String fixture() throws IOException {
        try (InputStream in = Form4ParserTest.class.getResourceAsStream("/edgar/form4-one-purchase.xml")) {
            assertNotNull(in, "fixture missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void onePurchaseByOfficerDirectorGivesOneTransactionWithEveryField() throws IOException {
        List<InsiderTransaction> txs = parser.parse(ACCESSION, fixture());

        assertEquals(1, txs.size());
        InsiderTransaction tx = txs.get(0);
        assertEquals(ACCESSION, tx.accessionNumber());
        assertEquals("0001234567", tx.issuerCik());
        assertEquals("EXWD", tx.issuerTicker());
        assertEquals("0007654321", tx.ownerCik());
        assertEquals("Doe Jane", tx.ownerName());
        assertEquals(Set.of(InsiderRole.DIRECTOR, InsiderRole.OFFICER), tx.roles());
        assertEquals("Chief Executive Officer", tx.officerTitle());
        assertEquals(LocalDate.of(2026, 12, 1), tx.transactionDate());
        assertEquals("P", tx.transactionCode());
        assertEquals(0, new BigDecimal("1000").compareTo(tx.shares()));
        assertEquals(new BigDecimal("12.34"), tx.pricePerShare());
        assertEquals('A', tx.acquiredDisposed());
        assertEquals(0, new BigDecimal("51000").compareTo(tx.sharesOwnedAfter()));
        assertTrue(tx.direct());
        assertFalse(tx.amendment());
    }

    @Test
    void amendedFilingIsMarkedAsAmendment() throws IOException {
        String xml = fixture().replace("<documentType>4</documentType>", "<documentType>4/A</documentType>");

        assertTrue(parser.parse(ACCESSION, xml).get(0).amendment());
    }

    @Test
    void otherDocumentTypeIsRefused() throws IOException {
        String xml = fixture().replace("<documentType>4</documentType>", "<documentType>5</documentType>");

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml));
        assertTrue(e.getMessage().contains("documentType"), e.getMessage());
    }

    @Test
    void indirectOwnershipIsNotDirect() throws IOException {
        String xml = fixture().replace("<value>D</value>\n                </directOrIndirectOwnership>",
                "<value>I</value>\n                </directOrIndirectOwnership>");

        assertFalse(parser.parse(ACCESSION, xml).get(0).direct());
    }

    @Test
    void missingPriceGivesNullPrice() throws IOException {
        String xml = fixture().replaceAll("(?s)<transactionPricePerShare>.*?</transactionPricePerShare>", "");

        assertNull(parser.parse(ACCESSION, xml).get(0).pricePerShare());
    }

    @Test
    void filingWithoutNonDerivativeTableGivesNoTransactions() throws IOException {
        String xml = fixture().replaceAll("(?s)<nonDerivativeTable>.*</nonDerivativeTable>", "");

        assertEquals(List.of(), parser.parse(ACCESSION, xml));
    }

    @Test
    void missingRequiredElementIsNamed() throws IOException {
        String xml = fixture().replace("<transactionCode>P</transactionCode>", "");

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml));
        assertEquals("edgar", e.source());
        assertTrue(e.getMessage().contains("transactionCode"), e.getMessage());
    }

    @Test
    void missingTickerIsNamed() throws IOException {
        String xml = fixture().replace("<issuerTradingSymbol>EXWD</issuerTradingSymbol>", "");

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml));
        assertTrue(e.getMessage().contains("issuerTradingSymbol"), e.getMessage());
    }

    @Test
    void malformedXmlIsASourceFailure() {
        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> parser.parse(ACCESSION, "<ownershipDocument><documentType>4</documentType>"));
        assertEquals("edgar", e.source());
    }

    @Test
    void doctypeIsRefused() throws IOException {
        String xml = fixture().replace("<?xml version=\"1.0\"?>",
                "<?xml version=\"1.0\"?><!DOCTYPE ownershipDocument [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>");

        assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml));
    }

    @Test
    void roleFlagOtherThanBooleanIsRefused() throws IOException {
        String xml = fixture().replace("<isDirector>1</isDirector>", "<isDirector>yes</isDirector>");

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml));
        assertTrue(e.getMessage().contains("isDirector"), e.getMessage());
    }
}
