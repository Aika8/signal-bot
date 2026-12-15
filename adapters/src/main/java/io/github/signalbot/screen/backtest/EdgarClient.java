package io.github.signalbot.screen.backtest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.edgar.EdgarPaths;
import io.github.signalbot.edgar.FormIndexParser;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Downloads the Form 4 filings of a date range from EDGAR for the backtest's R4 (D-010 §7). Plain class, no Spring
 * bean; it is only ever run by Aika with her own contact User-Agent, never by an agent or a test.
 *
 * <p>For each calendar day of the range it reads the daily form index, keeps the {@code 4} and {@code 4/A} rows and
 * merges them (accession, CIK, filing date; one row per accession) into {@code <data dir>/edgar/index.csv}. For each
 * kept filing not yet on disk it reads the filing's {@code index.json}, picks the filing's one {@code .xml} document
 * (the ownership XML that {@link io.github.signalbot.edgar.Form4Parser} reads, not the {@code .txt} submission) and
 * saves it as {@code <data dir>/edgar/<accession>.xml}. A filing whose XML is already there costs no request.
 *
 * <p>SEC asks for a contact User-Agent and at most 10 requests a second: every request carries the value of
 * {@value #USER_AGENT_ENV} (there is no default; without it the client refuses to start) and a request starts at
 * least {@link #MIN_INTERVAL} after the previous one has ended, so starts are at least that far apart too.
 *
 * <p>Errors are not data (D-001): a failed request or an unreadable answer throws {@link SourceFailureException}.
 * The one exception is a daily index that does not exist (HTTP 404): EDGAR publishes none for weekends and
 * holidays, so that day has no filings. A filing whose {@code index.json} lists no {@code .xml} document or several
 * is skipped and named in {@link Result#skipped()}, so one odd filing does not stop a multi-year load.
 */
public final class EdgarClient {

    /** Environment variable holding the contact User-Agent SEC asks for. */
    public static final String USER_AGENT_ENV = "SIGNALBOT_EDGAR_USER_AGENT";

    /**
     * Smallest gap between the end of one request and the start of the next (SEC: at most 10 requests a second).
     * Counting from the end, not the start, keeps the gap whatever the time a request takes to go out.
     */
    public static final Duration MIN_INTERVAL = Duration.ofMillis(100);

    /** Directory under the data dir. */
    public static final String EDGAR_DIR = "edgar";

    /** File of the kept index rows, under {@link #EDGAR_DIR}. */
    public static final String INDEX_FILE = "index.csv";

    /** Header of {@link #INDEX_FILE}. */
    public static final String INDEX_HEADER = "accession,cik,filingDate";

    private static final String SOURCE = "edgar";
    private static final Pattern ACCESSION = Pattern.compile("\\d{10}-\\d{2}-\\d{6}");
    private static final Pattern CIK = Pattern.compile("\\d{1,10}");

    /** Sleeps for a duration; replaced in tests. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    /** One kept index row. */
    public record Filing(String accession, String cik, LocalDate filingDate) {
        public Filing {
            Objects.requireNonNull(filingDate, "filingDate");
            if (accession == null || !ACCESSION.matcher(accession).matches()) {
                throw new IllegalArgumentException("malformed accession number: '" + accession + "'");
            }
            if (cik == null || !CIK.matcher(cik).matches()) {
                throw new IllegalArgumentException("malformed CIK: '" + cik + "'");
            }
        }
    }

    /** A filing that was not downloaded, with the reason. */
    public record Skipped(Filing filing, String reason) {
    }

    /**
     * What one {@link #fetch} did.
     *
     * @param filings    the Form 4/4A filings of the range, in index order, one per accession
     * @param downloaded how many XML documents were saved by this call
     * @param present    how many were already on disk
     * @param skipped    filings without exactly one XML document
     */
    public record Result(List<Filing> filings, int downloaded, int present, List<Skipped> skipped) {
        public Result {
            filings = List.copyOf(filings);
            skipped = List.copyOf(skipped);
        }
    }

    private final RestClient http;
    private final String userAgent;
    private final Path edgarDir;
    private final LongSupplier nanoTime;
    private final Sleeper sleeper;
    private final ObjectMapper json = new ObjectMapper();
    private long lastRequestNanos;
    private boolean anyRequest;

    /**
     * A client that writes under {@code <dataDir>/edgar}.
     *
     * @param env the environment; {@value #USER_AGENT_ENV} must be set and not blank
     * @throws IllegalStateException naming {@value #USER_AGENT_ENV} when it is missing or blank
     */
    public EdgarClient(RestClient http, Map<String, String> env, Path dataDir) {
        this(http, env, dataDir, System::nanoTime, d -> Thread.sleep(d));
    }

    EdgarClient(RestClient http, Map<String, String> env, Path dataDir, LongSupplier nanoTime, Sleeper sleeper) {
        this.http = Objects.requireNonNull(http, "http");
        this.userAgent = userAgent(Objects.requireNonNull(env, "env"));
        this.edgarDir = Objects.requireNonNull(dataDir, "dataDir").resolve(EDGAR_DIR);
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    private static String userAgent(Map<String, String> env) {
        String value = env.get(USER_AGENT_ENV);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(USER_AGENT_ENV + " is not set: SEC requires a contact User-Agent for "
                    + "EDGAR requests and there is no default; set it in your own environment");
        }
        return value.strip();
    }

    /**
     * Fetches every Form 4/4A filing filed from {@code from} to {@code to}, both included.
     *
     * @throws IllegalArgumentException if {@code from} is after {@code to}
     * @throws SourceFailureException   if a request fails or an answer cannot be read
     */
    public Result fetch(LocalDate from, LocalDate to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from " + from + " is after to " + to);
        }
        Map<String, Filing> byAccession = new LinkedHashMap<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            for (Filing f : filingsOf(day)) {
                byAccession.putIfAbsent(f.accession(), f);
            }
        }
        List<Filing> filings = List.copyOf(byAccession.values());
        createEdgarDir();
        mergeIndex(filings);

        int downloaded = 0;
        int present = 0;
        List<Skipped> skipped = new ArrayList<>();
        for (Filing f : filings) {
            Path target = edgarDir.resolve(f.accession() + ".xml");
            if (Files.exists(target)) {
                present++;
                continue;
            }
            List<String> xmls = xmlDocuments(f);
            if (xmls.size() != 1) {
                skipped.add(new Skipped(f, xmls.isEmpty() ? "index.json lists no .xml document"
                        : "index.json lists several .xml documents: " + String.join(", ", xmls)));
                continue;
            }
            String url = EdgarPaths.document(f.cik(), f.accession(), xmls.get(0));
            writeAtomically(target, get(url, false));
            downloaded++;
        }
        return new Result(filings, downloaded, present, skipped);
    }

    private List<Filing> filingsOf(LocalDate day) {
        String url = EdgarPaths.dailyFormIndex(day);
        byte[] body = get(url, true);
        if (body == null) {
            return List.of();
        }
        FormIndexParser.Index index = FormIndexParser.parse(
                new StringReader(new String(body, StandardCharsets.UTF_8)), FormIndexParser.SOURCE + ":" + day);
        List<Filing> filings = new ArrayList<>();
        for (FormIndexParser.Entry e : index.forms("4", "4/A")) {
            filings.add(new Filing(accessionOf(e.fileName(), url), Long.toString(e.cik()), e.dateFiled()));
        }
        return filings;
    }

    /** The accession from a file name like {@code edgar/data/9000001/0009000001-24-000002.txt}. */
    private static String accessionOf(String fileName, String url) {
        String last = fileName.substring(fileName.lastIndexOf('/') + 1);
        String accession = last.endsWith(".txt") ? last.substring(0, last.length() - 4) : last;
        if (!ACCESSION.matcher(accession).matches()) {
            throw new SourceFailureException(SOURCE, url + ": no accession number in file name '" + fileName + "'");
        }
        return accession;
    }

    private List<String> xmlDocuments(Filing f) {
        String url = EdgarPaths.document(f.cik(), f.accession(), "index.json");
        JsonNode items;
        try {
            items = json.readTree(get(url, false)).path("directory").path("item");
        } catch (IOException e) {
            throw new SourceFailureException(SOURCE, url + ": index.json does not parse: " + e.getMessage(), e);
        }
        if (!items.isArray()) {
            throw new SourceFailureException(SOURCE, url + ": index.json has no directory.item array");
        }
        List<String> xmls = new ArrayList<>();
        for (JsonNode item : items) {
            String name = item.path("name").asText("");
            if (name.toLowerCase(Locale.ROOT).endsWith(".xml")) {
                xmls.add(name);
            }
        }
        return xmls;
    }

    /** The body of a GET; {@code null} for a 404 when {@code missingIsEmpty}, else a 404 throws too. */
    private byte[] get(String url, boolean missingIsEmpty) {
        pace();
        try {
            byte[] body = http.get().uri(url).header(HttpHeaders.USER_AGENT, userAgent).retrieve().body(byte[].class);
            return body == null ? new byte[0] : body;
        } catch (HttpClientErrorException e) {
            if (missingIsEmpty && e.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                return null;
            }
            throw new SourceFailureException(SOURCE, url + ": HTTP " + e.getStatusCode().value(), e);
        } catch (RestClientException e) {
            throw new SourceFailureException(SOURCE, url + ": " + e.getMessage(), e);
        } finally {
            lastRequestNanos = nanoTime.getAsLong();
            anyRequest = true;
        }
    }

    /** Waits until {@link #MIN_INTERVAL} has passed since the previous request ended. */
    private void pace() {
        if (anyRequest) {
            long wait = MIN_INTERVAL.toNanos() - (nanoTime.getAsLong() - lastRequestNanos);
            if (wait > 0) {
                try {
                    sleeper.sleep(Duration.ofNanos(wait));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SourceFailureException(SOURCE, "interrupted while pacing requests", e);
                }
            }
        }
    }

    private void createEdgarDir() {
        try {
            Files.createDirectories(edgarDir);
        } catch (IOException e) {
            throw new SourceFailureException(SOURCE, "cannot create " + edgarDir + ": " + e.getMessage(), e);
        }
    }

    /** Adds the given rows to index.csv (a row already there by accession is kept), sorted by date, accession. */
    private void mergeIndex(List<Filing> filings) {
        Path file = edgarDir.resolve(INDEX_FILE);
        Map<String, Filing> rows = new LinkedHashMap<>();
        for (Filing f : readIndex(file)) {
            rows.put(f.accession(), f);
        }
        for (Filing f : filings) {
            rows.putIfAbsent(f.accession(), f);
        }
        StringBuilder out = new StringBuilder(INDEX_HEADER).append('\n');
        rows.values().stream()
                .sorted(Comparator.comparing(Filing::filingDate).thenComparing(Filing::accession))
                .forEach(f -> out.append(f.accession()).append(',').append(f.cik()).append(',')
                        .append(f.filingDate()).append('\n'));
        writeAtomically(file, out.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The rows of an index.csv; a missing file has none, a damaged one throws naming the line. */
    static List<Filing> readIndex(Path file) {
        if (!Files.exists(file)) {
            return List.of();
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SourceFailureException(SOURCE, "cannot read " + file + ": " + e.getMessage(), e);
        }
        if (lines.isEmpty() || !lines.get(0).equals(INDEX_HEADER)) {
            throw new SourceFailureException(SOURCE, file + ": line 1: header is not '" + INDEX_HEADER + "'");
        }
        List<Filing> rows = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.split(",", -1);
            try {
                if (parts.length != 3) {
                    throw new IllegalArgumentException("expected 3 fields, got " + parts.length);
                }
                rows.add(new Filing(parts[0], parts[1], LocalDate.parse(parts[2])));
            } catch (IllegalArgumentException | DateTimeParseException e) {
                throw new SourceFailureException(SOURCE, file + ": line " + (i + 1) + ": " + e.getMessage(), e);
            }
        }
        return rows;
    }

    private static void writeAtomically(Path target, byte[] content) {
        Path tmp = null;
        try {
            tmp = Files.createTempFile(target.getParent(), "." + target.getFileName(), ".tmp");
            Files.write(tmp, content);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException suppressed) {
                    e.addSuppressed(suppressed);
                }
            }
            throw new SourceFailureException(SOURCE, "cannot write " + target + ": " + e.getMessage(), e);
        }
    }
}
