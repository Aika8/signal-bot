package io.github.signalbot.scan;

import io.github.signalbot.application.scan.ListedSecurity;
import io.github.signalbot.domain.port.SourceFailureException;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads Nasdaq Trader's {@code nasdaqtraded.txt}: every security traded on a US exchange, one per line, fields split by
 * {@code |}, a header line first and a "File Creation Time" line last. Pure.
 *
 * <p>Strict (D-001): a missing column, a short line or a missing last line (a cut download) throws
 * {@link SourceFailureException}.
 */
final class NasdaqTradedParser {

    static final String SOURCE = "nasdaq symbol file";

    private static final String FOOTER = "File Creation Time";

    private NasdaqTradedParser() {
    }

    /** The securities by {@link #key}. */
    static Map<String, ListedSecurity> parse(String text) {
        List<String> lines = text == null ? List.of() : text.lines().filter(l -> !l.isBlank()).toList();
        if (lines.isEmpty()) {
            throw fail("empty file");
        }
        List<String> header = Arrays.stream(lines.get(0).split("\\|", -1)).map(String::strip).toList();
        int symbol = column(header, "Symbol");
        int name = column(header, "Security Name");
        int etf = column(header, "ETF");
        int testIssue = column(header, "Test Issue");
        int financialStatus = column(header, "Financial Status");
        if (!lines.get(lines.size() - 1).startsWith(FOOTER)) {
            throw fail("no '" + FOOTER + "' line at the end: the file is cut short");
        }
        Map<String, ListedSecurity> securities = new HashMap<>();
        for (int i = 1; i < lines.size() - 1; i++) {
            String[] fields = lines.get(i).split("\\|", -1);
            if (fields.length != header.size() || fields[symbol].isBlank()) {
                throw fail("line " + (i + 1) + " cannot be read: " + lines.get(i));
            }
            String ticker = fields[symbol].strip();
            securities.putIfAbsent(key(ticker), new ListedSecurity(ticker, fields[name].strip(),
                    "Y".equals(fields[etf].strip()), "Y".equals(fields[testIssue].strip()), fields[financialStatus]));
        }
        return securities;
    }

    /**
     * One spelling for both sources. A share class is {@code BRK.B} in both, but some feeds write {@code BRK-B} or
     * {@code BRK/B}; a preferred is {@code BAC$L} here and {@code BAC.PRL} at Alpaca; a warrant is {@code X.W} here
     * and {@code X.WS} there.
     */
    static String key(String symbol) {
        String key = symbol.strip().toUpperCase(Locale.ROOT)
                .replace("$", ".PR").replace('-', '.').replace('/', '.').replace(' ', '.');
        return key.endsWith(".WS") ? key.substring(0, key.length() - 1) : key;
    }

    private static int column(List<String> header, String name) {
        int index = header.indexOf(name);
        if (index < 0) {
            throw fail("no column '" + name + "' in the header: " + header);
        }
        return index;
    }

    private static SourceFailureException fail(String message) {
        return new SourceFailureException(SOURCE, message);
    }
}
