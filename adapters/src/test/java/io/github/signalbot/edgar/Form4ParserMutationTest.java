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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kills the mutants of {@link Form4Parser} that the other parser tests let survive (SB-716,
 * {@code docs/backlog/reports/SB-716.md}). Each test edits the synthetic {@code edgar/form4-one-purchase.xml} in one
 * place, or reads {@code edgar/form4-three-owners-titles.xml}.
 */
class Form4ParserMutationTest {

    private static final String ACCESSION = "0001234567-26-000099";

    private final Form4Parser parser = new Form4Parser();

    private static String fixture(String name) throws IOException {
        try (InputStream in = Form4ParserMutationTest.class.getResourceAsStream("/edgar/" + name)) {
            assertNotNull(in, "fixture missing: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The one-purchase fixture with {@code target} (which must occur exactly once) replaced. */
    private static String onePurchaseWith(String target, String replacement) throws IOException {
        String xml = fixture("form4-one-purchase.xml");
        int first = xml.indexOf(target);
        assertTrue(first >= 0 && first == xml.lastIndexOf(target), "not exactly once in the fixture: " + target);
        return xml.replace(target, replacement);
    }

    private InsiderTransaction single(String xml) {
        List<InsiderTransaction> txs = parser.parse(ACCESSION, xml);
        assertEquals(1, txs.size());
        return txs.get(0);
    }

    private SourceFailureException refused(String xml) {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml));
        assertEquals("edgar", e.source());
        assertTrue(e.getMessage().contains(ACCESSION), e.getMessage());
        return e;
    }

    @Test
    void blankDocumentIsRefusedAsEmptyBeforeAnyXmlParsing() {
        SourceFailureException e = refused("  \n ");
        assertTrue(e.getMessage().contains("empty Form 4 document"), e.getMessage());
    }

    @Test
    void officerTitleIsTheFirstNonBlankOneAndEveryOwnersRolesAreMerged() throws IOException {
        InsiderTransaction tx = single(fixture("form4-three-owners-titles.xml"));

        assertEquals("Chief Operating Officer", tx.officerTitle());
        assertEquals(Set.of(InsiderRole.OFFICER, InsiderRole.OTHER), tx.roles());
        assertEquals("0001111111", tx.ownerCik());
    }

    @Test
    void isOtherGivesTheOtherRole() throws IOException {
        InsiderTransaction tx = single(onePurchaseWith("<isOther>false</isOther>", "<isOther>1</isOther>"));

        assertEquals(Set.of(InsiderRole.DIRECTOR, InsiderRole.OFFICER, InsiderRole.OTHER), tx.roles());
    }

    @Test
    void roleFlagsIgnoreCase() throws IOException {
        String xml = onePurchaseWith("<isDirector>1</isDirector>", "<isDirector>TRUE</isDirector>")
                .replace("<isOfficer>true</isOfficer>", "<isOfficer>False</isOfficer>");

        assertEquals(Set.of(InsiderRole.DIRECTOR), single(xml).roles());
    }

    @Test
    void valueTheRecordRejectsIsASourceFailure() throws IOException {
        SourceFailureException e = refused(onePurchaseWith("<value>1000</value>", "<value>-1000</value>"));
        assertTrue(e.getMessage().contains("shares"), e.getMessage());
    }

    @Test
    void acquiredDisposedCodeMustBeExactlyAOrD() throws IOException {
        SourceFailureException e = refused(onePurchaseWith("<value>A</value>", "<value>AX</value>"));
        assertTrue(e.getMessage().contains("transactionAcquiredDisposedCode"), e.getMessage());
    }

    @Test
    void ownershipCodeOtherThanDOrIIsRefused() throws IOException {
        SourceFailureException e = refused(onePurchaseWith("<value>D</value>", "<value>X</value>"));
        assertTrue(e.getMessage().contains("directOrIndirectOwnership"), e.getMessage());
    }

    @Test
    void transactionDateWithTimeZoneOffsetKeepsTheDate() throws IOException {
        InsiderTransaction tx = single(onePurchaseWith("<value>2026-12-01</value>", "<value>2026-12-01-05:00</value>"));

        assertEquals(LocalDate.of(2026, 12, 1), tx.transactionDate());
    }

    @Test
    void invalidTransactionDateIsASourceFailureNamingTheElement() throws IOException {
        SourceFailureException e = refused(onePurchaseWith("<value>2026-12-01</value>", "<value>2026-13-45</value>"));
        assertTrue(e.getMessage().contains("transactionDate"), e.getMessage());
    }

    @Test
    void nonNumericSharesAreASourceFailureNamingTheElement() throws IOException {
        SourceFailureException e = refused(onePurchaseWith("<value>1000</value>", "<value>1,000</value>"));
        assertTrue(e.getMessage().contains("transactionShares"), e.getMessage());
    }

    @Test
    void textIsTrimmed() throws IOException {
        InsiderTransaction tx = single(onePurchaseWith("<issuerTradingSymbol>EXWD</issuerTradingSymbol>",
                "<issuerTradingSymbol>\n  EXWD \t</issuerTradingSymbol>"));

        assertEquals("EXWD", tx.issuerTicker());
    }

    @Test
    void blankRequiredElementCountsAsMissing() throws IOException {
        SourceFailureException e = refused(onePurchaseWith("<transactionCode>P</transactionCode>",
                "<transactionCode>  </transactionCode>"));
        assertTrue(e.getMessage().contains("transactionCode"), e.getMessage());
    }

    @Test
    void blankPriceIsNoPrice() throws IOException {
        InsiderTransaction tx = single(onePurchaseWith("<value>12.34</value>", "<value> </value>"));

        assertNull(tx.pricePerShare());
    }

    @Test
    void missingReportingOwnerIsASourceFailureNamingTheElement() throws IOException {
        String xml = fixture("form4-one-purchase.xml").replaceAll("(?s)<reportingOwner>.*</reportingOwner>", "");

        SourceFailureException e = refused(xml);
        assertTrue(e.getMessage().contains("reportingOwner"), e.getMessage());
    }

    @Test
    void everyNonDerivativeTransactionIsReturnedInDocumentOrder() throws IOException {
        String xml = fixture("form4-one-purchase.xml");
        int start = xml.indexOf("<nonDerivativeTransaction>");
        int end = xml.indexOf("</nonDerivativeTransaction>") + "</nonDerivativeTransaction>".length();
        String second = xml.substring(start, end).replace("<value>1000</value>", "<value>250</value>");
        xml = xml.substring(0, end) + second + xml.substring(end);

        List<InsiderTransaction> txs = parser.parse(ACCESSION, xml);

        assertEquals(2, txs.size());
        assertEquals(0, new BigDecimal("1000").compareTo(txs.get(0).shares()));
        assertEquals(0, new BigDecimal("250").compareTo(txs.get(1).shares()));
    }
}
