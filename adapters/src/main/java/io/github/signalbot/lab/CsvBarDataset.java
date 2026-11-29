package io.github.signalbot.lab;

import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Daily bars of several symbols read from one CSV file — the lab's offline input.
 *
 * <p>Format: UTF-8, a header line {@code symbol,date,open,high,low,close,volume}, then one bar per line. Dates are
 * ISO ({@code 2024-01-02}), prices plain decimals, volume a whole number. Empty lines and lines starting with
 * {@code #} are ignored anywhere. Rows of different symbols may interleave, but within one symbol the dates must
 * strictly increase (no duplicate, no step back). A symbol may stop before the others (it stopped trading).
 *
 * <p>Errors are not data (D-001): a missing or wrong header, a wrong field count, a bad number or date, a bar that
 * {@link DailyBar} refuses (for example a high below the low) or an unsorted date throws
 * {@link SourceFailureException} naming the line. A file with only the header is an empty dataset.
 *
 * <p>Pure reading of a {@link Path} or {@link Reader}; no Spring bean.
 */
public final class CsvBarDataset {

    /** The expected header line. */
    public static final String HEADER = "symbol,date,open,high,low,close,volume";

    private static final int FIELDS = 7;

    private final Map<String, List<DailyBar>> barsBySymbol;

    private CsvBarDataset(Map<String, List<DailyBar>> barsBySymbol) {
        this.barsBySymbol = barsBySymbol;
    }

    /** Reads a CSV file; the source name in errors is {@code lab/csv:<file name>}. */
    public static CsvBarDataset read(Path file) {
        String source = "lab/csv:" + file.getFileName();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return read(reader, source);
        } catch (IOException e) {
            throw new SourceFailureException(source, "cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /**
     * Reads CSV text from a reader (not closed here).
     *
     * @param source short name of the input, used in error messages
     */
    public static CsvBarDataset read(Reader reader, String source) {
        BufferedReader in = reader instanceof BufferedReader b ? b : new BufferedReader(reader);
        Map<String, List<DailyBar>> bars = new TreeMap<>();
        boolean headerSeen = false;
        int lineNo = 0;
        try {
            String line;
            while ((line = in.readLine()) != null) {
                lineNo++;
                if (lineNo == 1 && line.startsWith("﻿")) {
                    line = line.substring(1);
                }
                String trimmed = line.strip();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                if (!headerSeen) {
                    if (!HEADER.equals(trimmed.replace(" ", ""))) {
                        throw failure(source, lineNo, "expected header '" + HEADER + "', got '" + trimmed + "'");
                    }
                    headerSeen = true;
                    continue;
                }
                parseRow(trimmed, lineNo, source, bars);
            }
        } catch (IOException | UncheckedIOException e) {
            throw new SourceFailureException(source, "read failed after line " + lineNo + ": " + e.getMessage(), e);
        }
        if (!headerSeen) {
            throw new SourceFailureException(source, "no header line '" + HEADER + "'");
        }
        Map<String, List<DailyBar>> frozen = new LinkedHashMap<>();
        bars.forEach((symbol, list) -> frozen.put(symbol, List.copyOf(list)));
        return new CsvBarDataset(Collections.unmodifiableMap(frozen));
    }

    /** Symbols in the file, sorted alphabetically. */
    public List<String> symbols() {
        return List.copyOf(barsBySymbol.keySet());
    }

    /** Bars of a symbol, oldest first; empty when the file has none for it. */
    public List<DailyBar> bars(String symbol) {
        return barsBySymbol.getOrDefault(symbol, List.of());
    }

    /** All bars by symbol (sorted by symbol), each list oldest first. */
    public Map<String, List<DailyBar>> barsBySymbol() {
        return barsBySymbol;
    }

    /** The last date of a symbol, if it has any bar. */
    public Optional<LocalDate> lastDate(String symbol) {
        List<DailyBar> list = bars(symbol);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(list.size() - 1).date());
    }

    private static void parseRow(String row, int lineNo, String source, Map<String, List<DailyBar>> bars) {
        String[] f = row.split(",", -1);
        if (f.length != FIELDS) {
            throw failure(source, lineNo, "expected " + FIELDS + " fields, got " + f.length);
        }
        String symbol = f[0].strip();
        if (symbol.isEmpty()) {
            throw failure(source, lineNo, "empty symbol");
        }
        LocalDate date;
        try {
            date = LocalDate.parse(f[1].strip());
        } catch (DateTimeParseException e) {
            throw failure(source, lineNo, "bad date '" + f[1].strip() + "'");
        }
        BigDecimal open = decimal(f[2], "open", lineNo, source);
        BigDecimal high = decimal(f[3], "high", lineNo, source);
        BigDecimal low = decimal(f[4], "low", lineNo, source);
        BigDecimal close = decimal(f[5], "close", lineNo, source);
        long volume;
        try {
            volume = Long.parseLong(f[6].strip());
        } catch (NumberFormatException e) {
            throw failure(source, lineNo, "bad volume '" + f[6].strip() + "'");
        }
        DailyBar bar;
        try {
            bar = new DailyBar(date, open, high, low, close, volume);
        } catch (IllegalArgumentException e) {
            throw failure(source, lineNo, symbol + ": " + e.getMessage());
        }
        List<DailyBar> list = bars.computeIfAbsent(symbol, s -> new ArrayList<>());
        if (!list.isEmpty()) {
            LocalDate previous = list.get(list.size() - 1).date();
            if (!date.isAfter(previous)) {
                throw failure(source, lineNo,
                        symbol + ": date " + date + " is not after the previous " + previous + " (unsorted dates)");
            }
        }
        list.add(bar);
    }

    private static BigDecimal decimal(String raw, String field, int lineNo, String source) {
        String value = raw.strip();
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            throw failure(source, lineNo, "bad number in " + field + " '" + value + "'");
        }
    }

    private static SourceFailureException failure(String source, int lineNo, String message) {
        return new SourceFailureException(source, "line " + lineNo + ": " + message);
    }
}
