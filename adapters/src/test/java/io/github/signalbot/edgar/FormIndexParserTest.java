package io.github.signalbot.edgar;

import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.edgar.FormIndexParser.Entry;
import io.github.signalbot.edgar.FormIndexParser.Index;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormIndexParserTest {

    private static Path fixture() throws Exception {
        return Path.of(FormIndexParserTest.class.getResource("/edgar/form-20240304.idx").toURI());
    }

    private static Index parse(String text) {
        return FormIndexParser.parse(new StringReader(text), "test");
    }

    /** A narrow layout with columns at offsets unlike the real file: proves they come from the header. */
    private static String narrow(String... rows) {
        StringBuilder sb = new StringBuilder("Synthetic index\n\n");
        sb.append("Form Type Company Name   CIK      Date Filed File Name\n");
        sb.append("-".repeat(60)).append('\n');
        for (String row : rows) {
            sb.append(row).append('\n');
        }
        return sb.toString();
    }

    @Test
    void readsEveryRowOfTheFixtureInFileOrder() throws Exception {
        Index index = FormIndexParser.parse(fixture());

        assertEquals(6, index.entries().size());
        assertEquals(new Entry("10-K", "EXAMPLE WIDGETS INC", 9000001L, LocalDate.of(2024, 3, 4),
                "edgar/data/9000001/0009000001-24-000001.txt"), index.entries().get(0));
        assertEquals(new Entry("8-K", "FICTIONAL FOODS CO", 9000004L, LocalDate.of(2024, 3, 4),
                "edgar/data/9000004/0009000004-24-000006.txt"), index.entries().get(5));
    }

    @Test
    void formsKeepsOnlyTheRequestedTypes() throws Exception {
        List<Entry> form4 = FormIndexParser.parse(fixture()).forms("4", "4/A");

        assertEquals(List.of("4", "4", "4/A"), form4.stream().map(Entry::formType).toList());
        assertEquals(List.of(9000001L, 9000002L, 9000003L), form4.stream().map(Entry::cik).toList());
        assertEquals("TEST HOLDINGS LTD", form4.get(2).company());
    }

    @Test
    void formsMatchesExactlyNotByPrefix() throws Exception {
        List<Entry> fours = FormIndexParser.parse(fixture()).forms("4");

        assertEquals(2, fours.size());
        assertTrue(fours.stream().noneMatch(e -> e.formType().equals("424B2") || e.formType().equals("4/A")));
    }

    @Test
    void columnPositionsComeFromTheHeaderLine() {
        Index index = parse(narrow(
                "4         ACME TOY CO    9000010  20240305   edgar/data/9000010/a.txt",
                "4/A       BETA SOUP INC  9000011  2024-03-05 edgar/data/9000011/b.txt"));

        assertEquals(List.of(
                new Entry("4", "ACME TOY CO", 9000010L, LocalDate.of(2024, 3, 5), "edgar/data/9000010/a.txt"),
                new Entry("4/A", "BETA SOUP INC", 9000011L, LocalDate.of(2024, 3, 5), "edgar/data/9000011/b.txt")),
                index.entries());
    }

    @Test
    void blankLinesAfterTheRuleAreIgnoredAndNoRowsIsEmpty() {
        assertTrue(parse(narrow("", "   ")).entries().isEmpty());
    }

    @Test
    void cikThatDoesNotParseThrowsWithTheLineNumber() {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parse(narrow(
                "4         ACME TOY CO    9000010  20240305   edgar/data/9000010/a.txt",
                "4         BETA SOUP INC  90X0011  20240305   edgar/data/9000011/b.txt")));

        assertTrue(e.getMessage().contains("line 6"), e.getMessage());
        assertTrue(e.getMessage().contains("CIK"), e.getMessage());
        assertEquals("test", e.source());
    }

    @Test
    void dateThatDoesNotParseThrowsWithTheLineNumber() {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parse(narrow(
                "4         ACME TOY CO    9000010  20241305   edgar/data/9000010/a.txt")));

        assertTrue(e.getMessage().contains("line 5"), e.getMessage());
        assertTrue(e.getMessage().contains("date"), e.getMessage());
    }

    @Test
    void truncatedRowThrowsWithTheLineNumber() {
        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> parse(narrow("4         ACME TOY CO    9000010")));

        assertTrue(e.getMessage().contains("line 5"), e.getMessage());
    }

    @Test
    void missingHeaderOrRuleThrows() {
        assertThrows(SourceFailureException.class, () -> parse("just some text\nno index here\n"));
        assertThrows(SourceFailureException.class, () -> parse(
                "Form Type Company Name   CIK      Date Filed File Name\n4 ACME 1 20240305 x\n"));
        assertThrows(SourceFailureException.class, () -> parse(""));
    }
}
