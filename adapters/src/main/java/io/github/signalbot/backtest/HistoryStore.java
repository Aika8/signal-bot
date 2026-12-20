package io.github.signalbot.backtest;

import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.lab.CsvBarDataset;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The local price history of the backtest, on disk and outside the repository (D-010 §6).
 *
 * <p>Layout under the root: {@code <SYM>.csv} holds the split-adjusted bars of a symbol, {@code <SYM>.raw.csv} its
 * raw (unadjusted) bars, and {@code _benchmark/SPY.csv} the benchmark's total-return series. Every file is in
 * {@link CsvBarDataset}'s format (header {@value CsvBarDataset#HEADER}, one symbol per file, oldest first) and is
 * read through it, so a damaged file throws {@link SourceFailureException} naming the line (D-001). A file that does
 * not exist is "no bars yet", not an error.
 *
 * <p>The root defaults to {@code $SIGNALBOT_DATA_DIR}, else {@code ~/.signal-bot/history}. A root inside a git
 * working tree (the root or any parent holds {@code .git}) is refused, so market data never ends up in a commit.
 * Writes go to a temporary file in the same directory and are moved over the old file.
 *
 * <p>Plain class, no Spring bean.
 */
public final class HistoryStore {

    /** Environment variable that overrides the default root. */
    public static final String DATA_DIR_ENV = "SIGNALBOT_DATA_DIR";

    /** Symbol of the benchmark series. */
    public static final String BENCHMARK_SYMBOL = "SPY";

    /** Directory (under the root) of the benchmark series. */
    public static final String BENCHMARK_DIR = "_benchmark";

    private static final String ADJUSTED_SUFFIX = ".csv";
    private static final String RAW_SUFFIX = ".raw.csv";
    private static final String SOURCE = "history";
    private static final Pattern SYMBOL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9.\\-]*");

    /** Which of a symbol's two price series. */
    public enum Series {
        /** Split-adjusted bars, for the rules (D-010 §4). */
        ADJUSTED,
        /** Raw bars, for price levels, volume in shares and share counts (D-010 §4). */
        RAW
    }

    private final Path root;

    /**
     * A store at the given root (created on the first write).
     *
     * @throws IllegalArgumentException if the root lies inside a git working tree
     */
    public HistoryStore(Path root) {
        Path absolute = Objects.requireNonNull(root, "root").toAbsolutePath().normalize();
        for (Path p = absolute; p != null; p = p.getParent()) {
            if (Files.exists(p.resolve(".git"))) {
                throw new IllegalArgumentException("history root " + absolute
                        + " is inside a git working tree (" + p + " holds .git); keep market data outside the repository");
            }
        }
        this.root = absolute;
    }

    /** A store at the default root: {@code $SIGNALBOT_DATA_DIR}, else {@code ~/.signal-bot/history}. */
    public static HistoryStore atDefaultRoot() {
        return new HistoryStore(defaultRoot(System.getenv(), System.getProperty("user.home")));
    }

    /**
     * The default root for an environment and a home directory: {@code SIGNALBOT_DATA_DIR} when set and not blank
     * (a leading {@code ~} means the home directory), else {@code <home>/.signal-bot/history}.
     */
    public static Path defaultRoot(Map<String, String> env, String userHome) {
        String dir = env.get(DATA_DIR_ENV);
        if (dir != null && !dir.isBlank()) {
            String value = dir.strip();
            if (value.equals("~")) {
                return Path.of(userHome);
            }
            if (value.startsWith("~/")) {
                return Path.of(userHome, value.substring(2));
            }
            return Path.of(value);
        }
        return Path.of(userHome, ".signal-bot", "history");
    }

    /** The absolute root directory. */
    public Path root() {
        return root;
    }

    /** Bars of a symbol's series, oldest first; empty when none are stored. */
    public List<DailyBar> bars(String symbol, Series series) {
        return read(file(symbol, series), symbol);
    }

    /** Split-adjusted bars of a symbol, oldest first. */
    public List<DailyBar> adjusted(String symbol) {
        return bars(symbol, Series.ADJUSTED);
    }

    /** Raw bars of a symbol, oldest first. */
    public List<DailyBar> raw(String symbol) {
        return bars(symbol, Series.RAW);
    }

    /**
     * Rewrites a symbol whole: both series are replaced by the given bars. Both are validated before either file
     * is written, so bad input leaves both files as they were.
     */
    public void replace(String symbol, List<DailyBar> adjusted, List<DailyBar> raw) {
        List<DailyBar> newAdjusted = merge(List.of(), adjusted);
        List<DailyBar> newRaw = merge(List.of(), raw);
        write(file(symbol, Series.ADJUSTED), symbol, newAdjusted);
        write(file(symbol, Series.RAW), symbol, newRaw);
    }

    /** Replaces one series of a symbol by the given bars (any order; one bar per date). */
    public void replace(String symbol, Series series, List<DailyBar> bars) {
        write(file(symbol, series), symbol, merge(List.of(), bars));
    }

    /**
     * Appends to both series of a symbol. Both stored series are read and both merges done before either file is
     * written, so a damaged file or bad input leaves both files as they were.
     */
    public void append(String symbol, List<DailyBar> adjusted, List<DailyBar> raw) {
        Path adjustedFile = file(symbol, Series.ADJUSTED);
        Path rawFile = file(symbol, Series.RAW);
        List<DailyBar> newAdjusted = merge(read(adjustedFile, symbol), adjusted);
        List<DailyBar> newRaw = merge(read(rawFile, symbol), raw);
        write(adjustedFile, symbol, newAdjusted);
        write(rawFile, symbol, newRaw);
    }

    /**
     * Adds bars to one series of a symbol; the file stays sorted by date with one row per date, and a given bar
     * replaces a stored bar of the same date.
     */
    public void append(String symbol, Series series, List<DailyBar> bars) {
        Path file = file(symbol, series);
        write(file, symbol, merge(read(file, symbol), bars));
    }

    /** The benchmark's total-return bars, oldest first; empty when none are stored. */
    public List<DailyBar> benchmark() {
        return read(benchmarkFile(), BENCHMARK_SYMBOL);
    }

    /** Replaces the benchmark series. */
    public void replaceBenchmark(List<DailyBar> bars) {
        write(benchmarkFile(), BENCHMARK_SYMBOL, merge(List.of(), bars));
    }

    /** Adds bars to the benchmark series, like {@link #append(String, Series, List)}. */
    public void appendBenchmark(List<DailyBar> bars) {
        Path file = benchmarkFile();
        write(file, BENCHMARK_SYMBOL, merge(read(file, BENCHMARK_SYMBOL), bars));
    }

    /** Symbols with at least one stored series, sorted; the benchmark directory is not a symbol. */
    public List<String> symbols() {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        Set<String> symbols = new TreeSet<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(root, "*" + ADJUSTED_SUFFIX)) {
            for (Path f : files) {
                if (!Files.isRegularFile(f)) {
                    continue;
                }
                String name = f.getFileName().toString();
                String symbol = name.endsWith(RAW_SUFFIX)
                        ? name.substring(0, name.length() - RAW_SUFFIX.length())
                        : name.substring(0, name.length() - ADJUSTED_SUFFIX.length());
                if (SYMBOL.matcher(symbol).matches()) {
                    symbols.add(symbol);
                }
            }
        } catch (IOException e) {
            throw new SourceFailureException(SOURCE, "cannot list " + root + ": " + e.getMessage(), e);
        }
        return List.copyOf(symbols);
    }

    /** The last date of a symbol's split-adjusted series, if any bar is stored. */
    public Optional<LocalDate> lastDate(String symbol) {
        return lastDate(symbol, Series.ADJUSTED);
    }

    /** The last date of one series of a symbol, if any bar is stored. */
    public Optional<LocalDate> lastDate(String symbol, Series series) {
        List<DailyBar> bars = bars(symbol, series);
        return bars.isEmpty() ? Optional.empty() : Optional.of(bars.get(bars.size() - 1).date());
    }

    private Path file(String symbol, Series series) {
        requireSymbol(symbol);
        return root.resolve(symbol + (series == Series.RAW ? RAW_SUFFIX : ADJUSTED_SUFFIX));
    }

    private Path benchmarkFile() {
        return root.resolve(BENCHMARK_DIR).resolve(BENCHMARK_SYMBOL + ADJUSTED_SUFFIX);
    }

    /**
     * Whether {@code symbol} can name a stored series: the one test every method that takes a symbol applies. A
     * caller with symbols from outside (an assets list) checks here first instead of catching the
     * {@link IllegalArgumentException} those methods throw.
     */
    public static boolean isStorable(String symbol) {
        return symbol != null && SYMBOL.matcher(symbol).matches() && !symbol.toLowerCase().endsWith(".raw");
    }

    private static void requireSymbol(String symbol) {
        if (!isStorable(symbol)) {
            throw new IllegalArgumentException("not a storable symbol: '" + symbol + "'");
        }
    }

    private static List<DailyBar> read(Path file, String symbol) {
        if (!Files.exists(file)) {
            return List.of();
        }
        CsvBarDataset data = CsvBarDataset.read(file);
        for (String other : data.symbols()) {
            if (!other.equals(symbol)) {
                throw new SourceFailureException(SOURCE,
                        file + " holds bars of '" + other + "', expected only '" + symbol + "'");
            }
        }
        return data.bars(symbol);
    }

    private static List<DailyBar> merge(List<DailyBar> stored, List<DailyBar> added) {
        Map<LocalDate, DailyBar> byDate = new TreeMap<>();
        for (DailyBar bar : stored) {
            byDate.put(bar.date(), bar);
        }
        Set<LocalDate> seen = new TreeSet<>();
        for (DailyBar bar : added) {
            Objects.requireNonNull(bar, "bar");
            if (!seen.add(bar.date())) {
                throw new IllegalArgumentException("two bars for " + bar.date());
            }
            byDate.put(bar.date(), bar);
        }
        return List.copyOf(byDate.values());
    }

    private static void write(Path file, String symbol, List<DailyBar> bars) {
        try {
            Path dir = file.getParent();
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
            try {
                try (BufferedWriter out = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                    out.write(CsvBarDataset.HEADER);
                    out.newLine();
                    for (DailyBar bar : bars) {
                        out.write(symbol + ',' + bar.date() + ',' + bar.open().toPlainString() + ','
                                + bar.high().toPlainString() + ',' + bar.low().toPlainString() + ','
                                + bar.close().toPlainString() + ',' + bar.volume());
                        out.newLine();
                    }
                }
                try {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }
}
