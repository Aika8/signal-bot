package io.github.signalbot.edgar;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.port.SourceFailureException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Recent Form 4 filings of one company, read from SEC's company submissions file
 * ({@code CIK##########.json}). Pure: it reads a saved file's content, never the network.
 *
 * <p>Only {@code filings.recent} is read: an object of parallel arrays where index {@code i} of
 * {@code accessionNumber}, {@code form}, {@code filingDate}, {@code reportDate} and {@code primaryDocument}
 * describes one filing. {@code filings.files} — the list of older pages, each a separate file — is
 * <b>ignored</b>: a filing that SEC has already moved out of {@code recent} is not returned, so a caller that
 * needs a date range older than {@code recent} covers must read those pages itself.
 *
 * <p>The result is the rows whose form is exactly {@code 4} or {@code 4/A} and whose filing date lies in
 * {@code [from, to]} (both ends included), in file order (SEC lists newest first). Empty arrays, or no row in
 * range, give an empty list.
 *
 * <p>Errors are not data (D-001): a body that is not JSON, a missing {@code filings.recent}, one of the five
 * arrays missing or not an array, arrays of different lengths, or a selected row with a blank accession number
 * or primary document, or a filing date (or non-blank report date) that is not an ISO date, throws
 * {@link SourceFailureException}. A blank report date is {@code null} (SEC leaves it empty for some filings).
 * Rows of other forms are not validated beyond their form.
 */
public final class SubmissionsMapper {

    static final String SOURCE = "edgar/submissions";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> FORMS = Set.of("4", "4/A");
    private static final List<String> COLUMNS =
            List.of("accessionNumber", "form", "filingDate", "reportDate", "primaryDocument");

    private SubmissionsMapper() {
    }

    /**
     * One filing from {@code filings.recent}.
     *
     * @param reportDate the period of report, or {@code null} when SEC left it blank
     */
    public record Filing(String accessionNumber, String form, LocalDate filingDate, LocalDate reportDate,
                         String primaryDocument) {
        public Filing {
            Objects.requireNonNull(accessionNumber, "accessionNumber");
            Objects.requireNonNull(form, "form");
            Objects.requireNonNull(filingDate, "filingDate");
            Objects.requireNonNull(primaryDocument, "primaryDocument");
        }
    }

    /** The Form 4 and 4/A filings in {@code filings.recent} filed between {@code from} and {@code to} inclusive. */
    public static List<Filing> form4Filings(String json, LocalDate from, LocalDate to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from " + from + " is after to " + to);
        }
        JsonNode recent = recent(json);
        List<JsonNode> columns = new ArrayList<>();
        for (String name : COLUMNS) {
            JsonNode column = recent.get(name);
            if (column == null || !column.isArray()) {
                throw new SourceFailureException(SOURCE, "filings.recent." + name + " is missing or not an array");
            }
            columns.add(column);
        }
        int size = columns.get(0).size();
        for (int c = 1; c < columns.size(); c++) {
            if (columns.get(c).size() != size) {
                throw new SourceFailureException(SOURCE, "filings.recent arrays differ in length: "
                        + COLUMNS.get(0) + "=" + size + ", " + COLUMNS.get(c) + "=" + columns.get(c).size());
            }
        }
        List<Filing> filings = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            String form = text(columns.get(1), i);
            if (!FORMS.contains(form)) {
                continue;
            }
            LocalDate filingDate = date(columns.get(2), i, "filingDate");
            if (filingDate == null) {
                throw fail(i, "blank filingDate");
            }
            if (filingDate.isBefore(from) || filingDate.isAfter(to)) {
                continue;
            }
            String accession = required(columns.get(0), i, "accessionNumber");
            LocalDate reportDate = date(columns.get(3), i, "reportDate");
            String document = required(columns.get(4), i, "primaryDocument");
            filings.add(new Filing(accession, form, filingDate, reportDate, document));
        }
        return filings;
    }

    private static JsonNode recent(String json) {
        if (json == null || json.isBlank()) {
            throw new SourceFailureException(SOURCE, "empty submissions file");
        }
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new SourceFailureException(SOURCE, "submissions file is not valid JSON", e);
        }
        JsonNode recent = root == null ? null : root.path("filings").get("recent");
        if (recent == null || !recent.isObject()) {
            throw new SourceFailureException(SOURCE, "missing or non-object 'filings.recent'");
        }
        return recent;
    }

    private static String text(JsonNode column, int i) {
        JsonNode value = column.get(i);
        return value == null || value.isNull() ? "" : value.asText().strip();
    }

    private static String required(JsonNode column, int i, String name) {
        String value = text(column, i);
        if (value.isEmpty()) {
            throw fail(i, "blank " + name);
        }
        return value;
    }

    private static LocalDate date(JsonNode column, int i, String name) {
        String value = text(column, i);
        if (value.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw fail(i, name + " is not an ISO date: '" + value + "'");
        }
    }

    private static SourceFailureException fail(int i, String message) {
        return new SourceFailureException(SOURCE, "filings.recent row " + i + ": " + message);
    }
}
