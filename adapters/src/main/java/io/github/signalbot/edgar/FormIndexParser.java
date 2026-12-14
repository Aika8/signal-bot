package io.github.signalbot.edgar;

import io.github.signalbot.domain.port.SourceFailureException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Reads an EDGAR daily index sorted by form type ({@code form.idx}) from a saved file.
 *
 * <p>The format: free-text preamble lines, then a header line naming the columns {@code Form Type},
 * {@code Company Name}, {@code CIK}, {@code Date Filed} and {@code File Name}, then a rule of dashes, then one
 * fixed-width row per filing. The column boundaries are taken from where each name starts in the header line —
 * never from hard-coded offsets. The last column runs to the end of the line. Dates are {@code yyyyMMdd} (daily
 * index) or ISO {@code yyyy-MM-dd} (quarterly index). Blank lines after the rule are ignored.
 *
 * <p>Errors are not data (D-001): no header followed by a dashed rule, a row too short to reach the last column,
 * an empty field, a CIK that is not a positive whole number or a date that does not parse throws
 * {@link SourceFailureException} naming the line number. An index with no rows is an empty result.
 *
 * <p>Pure reading of a {@link Path} or {@link Reader}; no network, no Spring bean.
 */
public final class FormIndexParser {

    /** Source name used in errors when none is given. */
    public static final String SOURCE = "edgar/form-index";

    private static final String FORM_TYPE = "Form Type";
    private static final String COMPANY = "Company Name";
    private static final String CIK = "CIK";
    private static final String DATE_FILED = "Date Filed";
    private static final String FILE_NAME = "File Name";

    private static final DateTimeFormatter BASIC_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private FormIndexParser() {
    }

    /** One row of the index. */
    public record Entry(String formType, String company, long cik, LocalDate dateFiled, String fileName) {
        public Entry {
            Objects.requireNonNull(formType, "formType");
            Objects.requireNonNull(company, "company");
            Objects.requireNonNull(dateFiled, "dateFiled");
            Objects.requireNonNull(fileName, "fileName");
            if (cik <= 0) {
                throw new IllegalArgumentException("cik must be positive: " + cik);
            }
        }
    }

    /** The rows of one index file, in file order. */
    public record Index(List<Entry> entries) {
        public Index {
            entries = List.copyOf(entries);
        }

        /** The rows whose form type is exactly one of {@code formTypes} (e.g. {@code "4", "4/A"}), in file order. */
        public List<Entry> forms(String... formTypes) {
            Set<String> wanted = Set.of(formTypes);
            return entries.stream().filter(e -> wanted.contains(e.formType())).toList();
        }
    }

    /** Reads a saved index file; the source name in errors is {@code edgar/form-index:<file name>}. */
    public static Index parse(Path file) {
        String source = SOURCE + ":" + file.getFileName();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(reader, source);
        } catch (IOException e) {
            throw new SourceFailureException(source, "cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /**
     * Reads index text from a reader (not closed here).
     *
     * @param source short name of the input, used in error messages
     */
    public static Index parse(Reader reader, String source) {
        BufferedReader in = reader instanceof BufferedReader b ? b : new BufferedReader(reader);
        try {
            return read(in, source);
        } catch (IOException e) {
            throw new SourceFailureException(source, "cannot read index: " + e.getMessage(), e);
        }
    }

    private static Index read(BufferedReader in, String source) throws IOException {
        Columns columns = null;
        String previous = null;
        int lineNo = 0;
        List<Entry> entries = new ArrayList<>();
        String line;
        while ((line = in.readLine()) != null) {
            lineNo++;
            if (columns == null) {
                if (previous != null && isRule(line)) {
                    columns = Columns.of(previous);
                }
                previous = line;
                continue;
            }
            if (line.isBlank()) {
                continue;
            }
            entries.add(row(line, lineNo, columns, source));
        }
        if (columns == null) {
            throw new SourceFailureException(source,
                    "no header line with the columns " + String.join(", ", FORM_TYPE, COMPANY, CIK, DATE_FILED,
                            FILE_NAME) + " followed by a dashed rule");
        }
        return new Index(entries);
    }

    private static boolean isRule(String line) {
        String s = line.strip();
        return s.length() >= 3 && s.chars().allMatch(c -> c == '-');
    }

    private static Entry row(String line, int lineNo, Columns c, String source) {
        if (line.length() <= c.fileName) {
            throw fail(source, lineNo, "row ends before the column '" + FILE_NAME + "'");
        }
        String formType = field(line, c.formType, c.company, FORM_TYPE, lineNo, source);
        String company = field(line, c.company, c.cik, COMPANY, lineNo, source);
        String cikText = field(line, c.cik, c.dateFiled, CIK, lineNo, source);
        String dateText = field(line, c.dateFiled, c.fileName, DATE_FILED, lineNo, source);
        String fileName = field(line, c.fileName, line.length(), FILE_NAME, lineNo, source);
        return new Entry(formType, company, cik(cikText, lineNo, source), date(dateText, lineNo, source), fileName);
    }

    private static String field(String line, int from, int to, String name, int lineNo, String source) {
        String value = line.substring(from, Math.min(to, line.length())).strip();
        if (value.isEmpty()) {
            throw fail(source, lineNo, "empty '" + name + "'");
        }
        return value;
    }

    private static long cik(String text, int lineNo, String source) {
        if (!text.chars().allMatch(ch -> ch >= '0' && ch <= '9')) {
            throw fail(source, lineNo, "CIK is not a whole number: '" + text + "'");
        }
        try {
            long cik = Long.parseLong(text);
            if (cik <= 0) {
                throw fail(source, lineNo, "CIK must be positive: '" + text + "'");
            }
            return cik;
        } catch (NumberFormatException e) {
            throw fail(source, lineNo, "CIK is not a whole number: '" + text + "'");
        }
    }

    private static LocalDate date(String text, int lineNo, String source) {
        try {
            return text.length() == 8 ? LocalDate.parse(text, BASIC_DATE) : LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw fail(source, lineNo, "date filed does not parse: '" + text + "'");
        }
    }

    private static SourceFailureException fail(String source, int lineNo, String message) {
        return new SourceFailureException(source, "line " + lineNo + ": " + message);
    }

    private record Columns(int formType, int company, int cik, int dateFiled, int fileName) {

        static Columns of(String header) {
            int formType = header.indexOf(FORM_TYPE);
            int company = header.indexOf(COMPANY);
            int cik = header.indexOf(CIK, Math.max(company, 0));
            int dateFiled = header.indexOf(DATE_FILED);
            int fileName = header.indexOf(FILE_NAME);
            boolean ordered = formType >= 0 && formType < company && company < cik && cik < dateFiled
                    && dateFiled < fileName;
            return ordered ? new Columns(formType, company, cik, dateFiled, fileName) : null;
        }
    }
}
