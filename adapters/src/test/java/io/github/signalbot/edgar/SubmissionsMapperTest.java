package io.github.signalbot.edgar;

import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.edgar.SubmissionsMapper.Filing;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubmissionsMapperTest {

    private static final LocalDate MAR_1 = LocalDate.of(2024, 3, 1);
    private static final LocalDate MAR_31 = LocalDate.of(2024, 3, 31);

    private static String fixture(String name) throws IOException {
        try (InputStream in = SubmissionsMapperTest.class.getResourceAsStream("/edgar/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String recent(String arrays) {
        return "{\"filings\": {\"recent\": {" + arrays + "}, \"files\": []}}";
    }

    @Test
    void returnsForm4AndAmendmentsInRangeInFileOrder() throws IOException {
        List<Filing> filings = SubmissionsMapper.form4Filings(fixture("submissions-CIK0009900001.json"), MAR_1, MAR_31);

        assertEquals(List.of(
                new Filing("0009900001-24-000007", "4", LocalDate.of(2024, 3, 20), LocalDate.of(2024, 3, 18),
                        "xslF345X05/form4-7.xml"),
                new Filing("0009900001-24-000006", "4/A", LocalDate.of(2024, 3, 15), LocalDate.of(2024, 3, 13),
                        "xslF345X05/form4a-6.xml"),
                new Filing("0009900001-24-000004", "4", LocalDate.of(2024, 3, 10), LocalDate.of(2024, 3, 8),
                        "xslF345X05/form4-4.xml"),
                new Filing("0009900001-24-000003", "4", LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 4),
                        "xslF345X05/form4-3.xml")), filings);
    }

    @Test
    void rangeIncludesBothEnds() throws IOException {
        String json = fixture("submissions-CIK0009900001.json");

        List<Filing> filings = SubmissionsMapper.form4Filings(json, LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 10));

        assertEquals(List.of("0009900001-24-000004", "0009900001-24-000003"),
                filings.stream().map(Filing::accessionNumber).toList());
    }

    @Test
    void oneDayRangeAndNoMatchGiveOnlyThatDayOrNothing() throws IOException {
        String json = fixture("submissions-CIK0009900001.json");

        assertEquals(List.of("0009900001-24-000001"), SubmissionsMapper
                .form4Filings(json, LocalDate.of(2024, 2, 20), LocalDate.of(2024, 2, 20))
                .stream().map(Filing::accessionNumber).toList());
        assertTrue(SubmissionsMapper.form4Filings(json, LocalDate.of(2024, 4, 1), LocalDate.of(2024, 4, 30)).isEmpty());
    }

    @Test
    void otherFormsAreLeftOutEvenInRange() throws IOException {
        List<Filing> filings = SubmissionsMapper.form4Filings(fixture("submissions-CIK0009900001.json"), MAR_1, MAR_31);

        assertTrue(filings.stream().allMatch(f -> f.form().equals("4") || f.form().equals("4/A")));
    }

    @Test
    void emptyArraysGiveNoFilings() {
        String json = recent("\"accessionNumber\": [], \"form\": [], \"filingDate\": [], \"reportDate\": [],"
                + " \"primaryDocument\": []");

        assertTrue(SubmissionsMapper.form4Filings(json, MAR_1, MAR_31).isEmpty());
    }

    @Test
    void blankReportDateIsNull() {
        String json = recent("\"accessionNumber\": [\"a-1\"], \"form\": [\"4\"], \"filingDate\": [\"2024-03-02\"],"
                + " \"reportDate\": [\"\"], \"primaryDocument\": [\"f.xml\"]");

        List<Filing> filings = SubmissionsMapper.form4Filings(json, MAR_1, MAR_31);

        assertEquals(1, filings.size());
        assertNull(filings.get(0).reportDate());
    }

    @Test
    void arraysOfDifferentLengthsThrow() throws IOException {
        String json = fixture("submissions-uneven-arrays.json");

        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> SubmissionsMapper.form4Filings(json, MAR_1, MAR_31));
        assertEquals("edgar/submissions", e.source());
        assertTrue(e.getMessage().contains("reportDate"), e.getMessage());
    }

    @Test
    void missingRecentOrMissingArrayThrows() {
        assertThrows(SourceFailureException.class,
                () -> SubmissionsMapper.form4Filings("{\"filings\": {\"files\": []}}", MAR_1, MAR_31));
        assertThrows(SourceFailureException.class,
                () -> SubmissionsMapper.form4Filings("{\"cik\": \"9900001\"}", MAR_1, MAR_31));
        String noDocument = recent("\"accessionNumber\": [], \"form\": [], \"filingDate\": [], \"reportDate\": []");
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings(noDocument, MAR_1, MAR_31));
        String notArray = recent("\"accessionNumber\": [], \"form\": \"4\", \"filingDate\": [], \"reportDate\": [],"
                + " \"primaryDocument\": []");
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings(notArray, MAR_1, MAR_31));
    }

    @Test
    void emptyOrInvalidBodyThrows() {
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings("", MAR_1, MAR_31));
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings(null, MAR_1, MAR_31));
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings("{not json", MAR_1, MAR_31));
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings("[]", MAR_1, MAR_31));
    }

    @Test
    void selectedRowWithBadDateOrBlankFieldThrows() {
        String badFilingDate = recent("\"accessionNumber\": [\"a-1\"], \"form\": [\"4\"],"
                + " \"filingDate\": [\"20240302\"], \"reportDate\": [\"\"], \"primaryDocument\": [\"f.xml\"]");
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings(badFilingDate, MAR_1, MAR_31));
        String badReportDate = recent("\"accessionNumber\": [\"a-1\"], \"form\": [\"4\"],"
                + " \"filingDate\": [\"2024-03-02\"], \"reportDate\": [\"soon\"], \"primaryDocument\": [\"f.xml\"]");
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings(badReportDate, MAR_1, MAR_31));
        String blankAccession = recent("\"accessionNumber\": [\"\"], \"form\": [\"4\"],"
                + " \"filingDate\": [\"2024-03-02\"], \"reportDate\": [\"\"], \"primaryDocument\": [\"f.xml\"]");
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings(blankAccession, MAR_1, MAR_31));
        String blankDocument = recent("\"accessionNumber\": [\"a-1\"], \"form\": [\"4/A\"],"
                + " \"filingDate\": [\"2024-03-02\"], \"reportDate\": [\"\"], \"primaryDocument\": [\" \"]");
        assertThrows(SourceFailureException.class, () -> SubmissionsMapper.form4Filings(blankDocument, MAR_1, MAR_31));
    }

    @Test
    void rowsOfOtherFormsAreNotValidated() {
        String json = recent("\"accessionNumber\": [\"\"], \"form\": [\"8-K\"], \"filingDate\": [\"bad\"],"
                + " \"reportDate\": [\"\"], \"primaryDocument\": [\"\"]");

        assertTrue(SubmissionsMapper.form4Filings(json, MAR_1, MAR_31).isEmpty());
    }

    @Test
    void fromAfterToIsACallerError() {
        assertThrows(IllegalArgumentException.class,
                () -> SubmissionsMapper.form4Filings(recent(""), MAR_31, MAR_1));
    }
}
