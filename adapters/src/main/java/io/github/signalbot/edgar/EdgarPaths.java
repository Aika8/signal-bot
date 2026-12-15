package io.github.signalbot.edgar;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Builds EDGAR archive URLs. Pure string building: no HTTP client, no User-Agent.
 *
 * <ul>
 *   <li>A filing document: {@code https://www.sec.gov/Archives/edgar/data/<cik>/<accession without dashes>/<document>},
 *       where the CIK is written without leading zeros ({@code 0000320193} becomes {@code 320193}).</li>
 *   <li>A daily form index: {@code https://www.sec.gov/Archives/edgar/daily-index/<year>/QTR<q>/form.<yyyyMMdd>.idx}.</li>
 * </ul>
 *
 * <p>An accession must be {@code NNNNNNNNNN-NN-NNNNNN} (10, 2 and 6 digits); a CIK must be 1 to 10 digits and
 * positive; a document must be a non-blank single file name (no {@code /}, {@code \}, or {@code ..}). Anything
 * else throws {@link IllegalArgumentException}.
 */
public final class EdgarPaths {

    public static final String ARCHIVES = "https://www.sec.gov/Archives/edgar";

    private static final Pattern ACCESSION = Pattern.compile("\\d{10}-\\d{2}-\\d{6}");
    private static final Pattern CIK = Pattern.compile("\\d{1,10}");

    private EdgarPaths() {
    }

    /** The URL of one document of a filing. */
    public static String document(String cik, String accession, String document) {
        return ARCHIVES + "/data/" + cikWithoutZeros(cik) + "/" + accessionFolder(accession) + "/"
                + documentName(document);
    }

    /** The URL of the daily form index ({@code form.yyyyMMdd.idx}) of the given date. */
    public static String dailyFormIndex(LocalDate date) {
        Objects.requireNonNull(date, "date");
        int quarter = (date.getMonthValue() - 1) / 3 + 1;
        // Locale.ROOT: %d must print ASCII digits even where the default locale uses other numerals.
        return String.format(Locale.ROOT, "%s/daily-index/%04d/QTR%d/form.%04d%02d%02d.idx", ARCHIVES,
                date.getYear(), quarter, date.getYear(), date.getMonthValue(), date.getDayOfMonth());
    }

    /** The accession number without dashes, the folder name EDGAR uses. */
    static String accessionFolder(String accession) {
        if (accession == null || !ACCESSION.matcher(accession).matches()) {
            throw new IllegalArgumentException("malformed accession number: '" + accession + "'");
        }
        return accession.replace("-", "");
    }

    static String cikWithoutZeros(String cik) {
        if (cik == null || !CIK.matcher(cik).matches()) {
            throw new IllegalArgumentException("malformed CIK: '" + cik + "'");
        }
        long value = Long.parseLong(cik);
        if (value <= 0) {
            throw new IllegalArgumentException("CIK must be positive: '" + cik + "'");
        }
        return Long.toString(value);
    }

    private static String documentName(String document) {
        if (document == null || document.isBlank() || !document.equals(document.strip())
                || document.contains("/") || document.contains("\\") || document.contains("..")) {
            throw new IllegalArgumentException("malformed document name: '" + document + "'");
        }
        return document;
    }
}
