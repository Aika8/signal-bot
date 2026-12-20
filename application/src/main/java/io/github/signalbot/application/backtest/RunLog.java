package io.github.signalbot.application.backtest;

import io.github.signalbot.application.lab.TimeSplits.Period;
import io.github.signalbot.application.lab.TimeSplits.Split;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * The run log of the backtest (DECISIONS.md, D-010 §8): every run appends one line to {@code docs/backtest/runs.md},
 * a markdown table, and the number of <em>variants</em> logged for a rule feeds the Bonferroni bar of its status.
 *
 * <p>A variant is a distinct set of rule parameters, period, split, max price and equity; R0's seed is not part of
 * it, and the current run counts. This class only formats, parses and counts lines; writing the file is the caller's
 * job (Aika commits it).
 *
 * <p>Pure: no framework, no I/O.
 */
public final class RunLog {

    /** The table header, as the first two rows of the log file. */
    public static final String HEADER =
            "| date | rule | parameters | period | split | max price | equity | seed | n | E | status |";
    /** The markdown separator row under {@link #HEADER}. */
    public static final String SEPARATOR = "|---|---|---|---|---|---|---|---|---|---|---|";

    /** The statuses of D-010 §8. */
    public static final Set<String> STATUSES = Set.of("VERIFIED", "CANDIDATE", "NOISE");

    private static final int COLUMNS = 11;
    private static final String NONE = "-";
    private static final String RANGE = "..";
    private static final String SPLIT = " / ";
    /**
     * The most integer digits a number in the log may have. Far above any real equity, price or E, and low enough
     * that {@code setScale(0)} on an exponent such as {@code 1E+99999999} is refused instead of allocating its digits.
     */
    private static final int MAX_INTEGER_DIGITS = 30;

    private RunLog() {
    }

    /**
     * One run.
     *
     * @param date           the day the run was made
     * @param ruleId         the entry rule, e.g. {@code R1}
     * @param ruleParameters the rule's parameters as one text (empty for none), best written by {@link #parameters};
     *                       compared as written
     * @param period         the whole period of history the run used
     * @param split          the train and test parts
     * @param maxPrice       the screener's max price, when the rule uses one
     * @param equity         the starting equity of the run
     * @param seed           the random seed (R0), when the run uses one; not part of the variant
     * @param n              the number of test trades
     * @param expectancy     E in R of the test trades; empty exactly when {@code n} is 0
     * @param status         one of {@link #STATUSES}
     */
    public record Line(LocalDate date, String ruleId, String ruleParameters, Period period, Split split,
                       Optional<BigDecimal> maxPrice, BigDecimal equity, OptionalLong seed, int n,
                       Optional<BigDecimal> expectancy, String status) {
        public Line {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(ruleId, "ruleId");
            Objects.requireNonNull(ruleParameters, "ruleParameters");
            Objects.requireNonNull(period, "period");
            Objects.requireNonNull(split, "split");
            Objects.requireNonNull(maxPrice, "maxPrice");
            Objects.requireNonNull(equity, "equity");
            Objects.requireNonNull(seed, "seed");
            Objects.requireNonNull(expectancy, "expectancy");
            Objects.requireNonNull(status, "status");
            // A negative scale (1E+6) prints as plain digits and parses back with scale 0; keep the two equal.
            maxPrice = maxPrice.map(RunLog::nonNegativeScale);
            equity = nonNegativeScale(equity);
            expectancy = expectancy.map(RunLog::nonNegativeScale);
            if (ruleId.isBlank() || !ruleId.equals(ruleId.strip()) || ruleId.chars().anyMatch(Character::isWhitespace)
                    || ruleId.contains("|") || ruleId.equals(NONE)) {
                throw new IllegalArgumentException("rule id must be one word without '|': '" + ruleId + "'");
            }
            if (!ruleParameters.equals(ruleParameters.strip()) || ruleParameters.contains("|")
                    || ruleParameters.contains("\n") || ruleParameters.contains("\r") || ruleParameters.equals(NONE)) {
                throw new IllegalArgumentException(
                        "rule parameters must be one trimmed line without '|' and not '-': '" + ruleParameters + "'");
            }
            if (maxPrice.isPresent() && maxPrice.get().signum() <= 0) {
                throw new IllegalArgumentException("max price must be positive: " + maxPrice.get());
            }
            if (equity.signum() <= 0) {
                throw new IllegalArgumentException("equity must be positive: " + equity);
            }
            if (n < 0) {
                throw new IllegalArgumentException("n must not be negative: " + n);
            }
            if ((n == 0) != expectancy.isEmpty()) {
                throw new IllegalArgumentException("E must be given exactly when there are trades: n " + n
                        + ", E " + expectancy.map(BigDecimal::toPlainString).orElse(NONE));
            }
            if (!STATUSES.contains(status)) {
                throw new IllegalArgumentException("status must be one of " + STATUSES + ": '" + status + "'");
            }
        }

        /** The variant this run belongs to: everything D-010 §8 counts, without the seed. */
        public Variant variant() {
            return new Variant(ruleId, ruleParameters, period, split,
                    maxPrice.map(BigDecimal::stripTrailingZeros), equity.stripTrailingZeros());
        }
    }

    /**
     * What makes two runs the same variant. Numbers are compared by value (100 and 100.00 are the same), the
     * parameters as written.
     */
    public record Variant(String ruleId, String ruleParameters, Period period, Split split,
                          Optional<BigDecimal> maxPrice, BigDecimal equity) {
    }

    /**
     * The one canonical text of a rule's parameters for {@link Line#ruleParameters()}: entries sorted by key
     * ({@link String#compareTo}), each written {@code key=value}, joined by {@code ;}. Two maps with equal entries
     * give the same text whatever their iteration order; the empty map gives the empty text.
     *
     * @throws IllegalArgumentException if a key is empty, or a key or value contains {@code |}, {@code ;},
     *                                  {@code =} or a line break, or starts or ends with whitespace
     * @throws NullPointerException     if the map, a key or a value is null
     */
    public static String parameters(Map<String, String> parameters) {
        Objects.requireNonNull(parameters, "parameters");
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "parameter key");
            String value = Objects.requireNonNull(entry.getValue(), "value of parameter " + key);
            if (key.isEmpty()) {
                throw new IllegalArgumentException("parameter key must not be empty");
            }
            checkParameterText("key", key);
            checkParameterText("value", value);
            sorted.put(key, value);
        }
        StringJoiner text = new StringJoiner(";");
        sorted.forEach((key, value) -> text.add(key + "=" + value));
        return text.toString();
    }

    private static void checkParameterText(String what, String text) {
        boolean forbidden = text.chars().anyMatch(c -> c == '|' || c == ';' || c == '=' || c == '\n' || c == '\r'
                || c == '\u0085' || c == '\u2028' || c == '\u2029');
        if (forbidden || !text.equals(text.strip())) {
            throw new IllegalArgumentException("parameter " + what
                    + " must not contain '|', ';', '=' or a line break, nor start or end with whitespace: '"
                    + text + "'");
        }
    }

    /** One markdown table row for {@code line}, without a line break. */
    public static String format(Line line) {
        Objects.requireNonNull(line, "line");
        return "| " + String.join(" | ",
                line.date().toString(),
                line.ruleId(),
                line.ruleParameters().isEmpty() ? NONE : line.ruleParameters(),
                formatPeriod(line.period()),
                formatPeriod(line.split().train()) + SPLIT + formatPeriod(line.split().test()),
                line.maxPrice().map(BigDecimal::toPlainString).orElse(NONE),
                line.equity().toPlainString(),
                line.seed().isPresent() ? Long.toString(line.seed().getAsLong()) : NONE,
                Integer.toString(line.n()),
                line.expectancy().map(BigDecimal::toPlainString).orElse(NONE),
                line.status()) + " |";
    }

    /**
     * Parses one table row written by {@link #format}.
     *
     * @throws IllegalArgumentException if the row is not a run line
     */
    public static Line parse(String row) {
        Objects.requireNonNull(row, "row");
        String trimmed = row.strip();
        if (!trimmed.startsWith("|") || !trimmed.endsWith("|") || trimmed.length() < 2) {
            throw new IllegalArgumentException("not a table row: '" + row + "'");
        }
        String[] cells = trimmed.substring(1, trimmed.length() - 1).split("\\|", -1);
        if (cells.length != COLUMNS) {
            throw new IllegalArgumentException(
                    "expected " + COLUMNS + " columns, found " + cells.length + ": '" + row + "'");
        }
        for (int i = 0; i < cells.length; i++) {
            cells[i] = cells[i].strip();
        }
        try {
            return new Line(
                    LocalDate.parse(cells[0]),
                    cells[1],
                    cells[2].equals(NONE) ? "" : cells[2],
                    parsePeriod(cells[3]),
                    parseSplit(cells[4]),
                    cells[5].equals(NONE) ? Optional.empty() : Optional.of(new BigDecimal(cells[5])),
                    new BigDecimal(cells[6]),
                    cells[7].equals(NONE) ? OptionalLong.empty() : OptionalLong.of(Long.parseLong(cells[7])),
                    Integer.parseInt(cells[8]),
                    cells[9].equals(NONE) ? Optional.empty() : Optional.of(new BigDecimal(cells[9])),
                    cells[10]);
        } catch (DateTimeParseException | NumberFormatException e) {
            throw new IllegalArgumentException("bad value in '" + row + "': " + e.getMessage(), e);
        }
    }

    /**
     * Parses the lines of a log file. Lines that are not table rows (headings, prose, blank lines), the
     * {@link #HEADER} and the {@link #SEPARATOR} are skipped; every other table row must be a run line.
     *
     * @throws IllegalArgumentException naming the 1-based number of the first malformed line
     */
    public static List<Line> parseAll(List<String> fileLines) {
        Objects.requireNonNull(fileLines, "fileLines");
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < fileLines.size(); i++) {
            String raw = fileLines.get(i);
            String trimmed = raw == null ? "" : raw.strip();
            if (!trimmed.startsWith("|") || isHeader(trimmed) || isSeparator(trimmed)) {
                continue;
            }
            try {
                lines.add(parse(trimmed));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("line " + (i + 1) + ": " + e.getMessage(), e);
            }
        }
        return List.copyOf(lines);
    }

    /**
     * The number of variants logged for {@code ruleId}, the {@code current} run included (so at least 1). Lines of
     * other rules do not count; runs that differ only in seed, date, n, E or status are one variant.
     *
     * @throws IllegalArgumentException if {@code current} is a run of another rule
     */
    public static int variants(List<Line> lines, String ruleId, Line current) {
        Objects.requireNonNull(lines, "lines");
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(current, "current");
        if (!current.ruleId().equals(ruleId)) {
            throw new IllegalArgumentException(
                    "current run is of rule " + current.ruleId() + ", not " + ruleId);
        }
        Set<Variant> distinct = new HashSet<>();
        distinct.add(current.variant());
        for (Line line : lines) {
            if (line.ruleId().equals(ruleId)) {
                distinct.add(line.variant());
            }
        }
        return distinct.size();
    }

    private static BigDecimal nonNegativeScale(BigDecimal value) {
        // long: precision - scale overflows int for 1E+2147483647.
        long integerDigits = (long) value.precision() - value.scale();
        if (integerDigits > MAX_INTEGER_DIGITS) {
            throw new IllegalArgumentException("number too large: more than " + MAX_INTEGER_DIGITS
                    + " integer digits (" + value + ")");
        }
        return value.scale() < 0 ? value.setScale(0) : value;
    }

    private static boolean isHeader(String trimmed) {
        return trimmed.replace(" ", "").equals(HEADER.replace(" ", ""));
    }

    private static boolean isSeparator(String trimmed) {
        return trimmed.matches("\\|(\\s*:?-+:?\\s*\\|)+");
    }

    private static String formatPeriod(Period period) {
        return period.start() + RANGE + period.end();
    }

    private static Period parsePeriod(String text) {
        int at = text.indexOf(RANGE);
        if (at < 0 || text.indexOf(RANGE, at + 1) >= 0) {
            throw new IllegalArgumentException("period must be 'start..end': '" + text + "'");
        }
        return new Period(LocalDate.parse(text.substring(0, at).strip()),
                LocalDate.parse(text.substring(at + RANGE.length()).strip()));
    }

    private static Split parseSplit(String text) {
        String[] parts = text.split(" / ", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("split must be 'train / test': '" + text + "'");
        }
        return new Split(parsePeriod(parts[0].strip()), parsePeriod(parts[1].strip()));
    }
}
