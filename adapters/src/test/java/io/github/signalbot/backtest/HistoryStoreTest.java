package io.github.signalbot.backtest;

import io.github.signalbot.backtest.HistoryStore.Series;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.annotation.Annotation;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HistoryStoreTest {

    @TempDir
    Path tmp;

    private static DailyBar bar(String date, String close) {
        BigDecimal c = new BigDecimal(close);
        return new DailyBar(LocalDate.parse(date), c, c.add(BigDecimal.ONE), c.subtract(BigDecimal.ONE), c, 1_000L);
    }

    private HistoryStore store() {
        return new HistoryStore(tmp.resolve("history"));
    }

    @Test
    void adjustedAndRawBarsReadBackEqual() {
        HistoryStore store = store();
        List<DailyBar> adjusted = List.of(bar("2024-01-02", "10.50"), bar("2024-01-03", "10.75"));
        List<DailyBar> raw = List.of(bar("2024-01-02", "21.00"), bar("2024-01-03", "21.5000"));

        store.replace("AAA", adjusted, raw);

        assertEquals(adjusted, store.adjusted("AAA"));
        assertEquals(raw, store.raw("AAA"));
        assertEquals(adjusted, store.bars("AAA", Series.ADJUSTED));
        assertTrue(Files.isRegularFile(store.root().resolve("AAA.csv")));
        assertTrue(Files.isRegularFile(store.root().resolve("AAA.raw.csv")));
    }

    @Test
    void filesAreInCsvBarDatasetFormat() throws Exception {
        HistoryStore store = store();
        store.replace("BRK.B", Series.ADJUSTED, List.of(bar("2024-01-02", "400.25")));

        List<String> lines = Files.readAllLines(store.root().resolve("BRK.B.csv"), StandardCharsets.UTF_8);
        assertEquals(List.of("symbol,date,open,high,low,close,volume",
                "BRK.B,2024-01-02,400.25,401.25,399.25,400.25,1000"), lines);
    }

    @Test
    void benchmarkLivesInItsOwnDirectory() {
        HistoryStore store = store();
        List<DailyBar> spy = List.of(bar("2024-01-02", "470.10"), bar("2024-01-03", "468.00"));

        store.replaceBenchmark(spy);

        assertTrue(Files.isRegularFile(store.root().resolve("_benchmark").resolve("SPY.csv")));
        assertEquals(spy, store.benchmark());
        assertEquals(List.of(), store.symbols());
        assertEquals(List.of(), store.adjusted("SPY"));

        store.appendBenchmark(List.of(bar("2024-01-04", "469.00")));
        assertEquals(3, store.benchmark().size());
    }

    @Test
    void replaceRewritesASymbolWhole() {
        HistoryStore store = store();
        store.replace("AAA", List.of(bar("2024-01-02", "10"), bar("2024-01-03", "11"), bar("2024-01-04", "12")),
                List.of(bar("2024-01-02", "20"), bar("2024-01-03", "22"), bar("2024-01-04", "24")));

        List<DailyBar> adjusted = List.of(bar("2024-01-03", "5.5"), bar("2024-01-04", "6"));
        List<DailyBar> raw = List.of(bar("2024-01-03", "22"), bar("2024-01-04", "24"));
        store.replace("AAA", adjusted, raw);

        assertEquals(adjusted, store.adjusted("AAA"));
        assertEquals(raw, store.raw("AAA"));
    }

    @Test
    void appendKeepsOneRowPerDateAndTheFileSorted() {
        HistoryStore store = store();
        store.append("AAA", Series.ADJUSTED, List.of(bar("2024-01-03", "11"), bar("2024-01-05", "13")));

        store.append("AAA", Series.ADJUSTED,
                List.of(bar("2024-01-08", "14"), bar("2024-01-02", "10"), bar("2024-01-05", "13.5")));

        assertEquals(List.of(bar("2024-01-02", "10"), bar("2024-01-03", "11"), bar("2024-01-05", "13.5"),
                bar("2024-01-08", "14")), store.adjusted("AAA"));
        assertEquals(List.of(), store.raw("AAA"));
    }

    @Test
    void appendRefusesTwoGivenBarsOfOneDate() {
        HistoryStore store = store();
        assertThrows(IllegalArgumentException.class, () -> store.append("AAA", Series.RAW,
                List.of(bar("2024-01-02", "10"), bar("2024-01-02", "11"))));
    }

    @Test
    void appendBothSeries() {
        HistoryStore store = store();
        store.append("AAA", List.of(bar("2024-01-02", "10")), List.of(bar("2024-01-02", "20")));
        store.append("AAA", List.of(bar("2024-01-03", "11")), List.of(bar("2024-01-03", "22")));

        assertEquals(2, store.adjusted("AAA").size());
        assertEquals(2, store.raw("AAA").size());
    }

    @Test
    void symbolsAndLastDate() {
        HistoryStore store = store();
        assertEquals(List.of(), store.symbols());
        assertEquals(Optional.empty(), store.lastDate("AAA"));

        store.replace("CCC", List.of(bar("2024-01-02", "10")), List.of(bar("2024-01-02", "10")));
        store.replace("AAA", List.of(bar("2024-01-02", "10"), bar("2024-01-04", "12")),
                List.of(bar("2024-01-02", "10"), bar("2024-01-03", "11")));
        store.replace("BBB", Series.RAW, List.of(bar("2024-01-02", "10")));
        store.replaceBenchmark(List.of(bar("2024-01-02", "470")));

        assertEquals(List.of("AAA", "BBB", "CCC"), store.symbols());
        assertEquals(Optional.of(LocalDate.parse("2024-01-04")), store.lastDate("AAA"));
        assertEquals(Optional.of(LocalDate.parse("2024-01-03")), store.lastDate("AAA", Series.RAW));
        assertEquals(Optional.empty(), store.lastDate("BBB"));
        assertEquals(Optional.of(LocalDate.parse("2024-01-02")), store.lastDate("CCC"));
    }

    @Test
    void aDamagedFileThrowsSourceFailure() throws Exception {
        HistoryStore store = store();
        Files.createDirectories(store.root());
        Files.writeString(store.root().resolve("AAA.csv"),
                "symbol,date,open,high,low,close,volume\nAAA,2024-01-02,10,9,11,10,100\n");
        assertThrows(SourceFailureException.class, () -> store.adjusted("AAA"));

        Files.writeString(store.root().resolve("BBB.csv"),
                "symbol,date,open,high,low,close,volume\nZZZ,2024-01-02,10,11,9,10,100\n");
        assertThrows(SourceFailureException.class, () -> store.adjusted("BBB"));
    }

    @Test
    void unsafeSymbolsAreRefused() {
        HistoryStore store = store();
        for (String symbol : List.of("", "../AAA", "a/b", "_benchmark", "AAA.raw", ".git")) {
            assertThrows(IllegalArgumentException.class, () -> store.adjusted(symbol), symbol);
        }
    }

    @Test
    void rootInsideAGitWorkingTreeIsRefused() throws Exception {
        Path repo = tmp.resolve("repo");
        Files.createDirectories(repo.resolve(".git"));
        assertThrows(IllegalArgumentException.class, () -> new HistoryStore(repo.resolve("data/history")));
        assertThrows(IllegalArgumentException.class, () -> new HistoryStore(repo));

        Path worktree = tmp.resolve("worktree");
        Files.createDirectories(worktree);
        Files.writeString(worktree.resolve(".git"), "gitdir: /elsewhere\n");
        assertThrows(IllegalArgumentException.class, () -> new HistoryStore(worktree.resolve("history")));
    }

    @Test
    void defaultRootComesFromTheEnvironmentOrTheHomeDirectory() {
        assertEquals(Path.of("/data/bars"), HistoryStore.defaultRoot(Map.of("SIGNALBOT_DATA_DIR", "/data/bars"), "/home/x"));
        assertEquals(Path.of("/home/x/bars"), HistoryStore.defaultRoot(Map.of("SIGNALBOT_DATA_DIR", "~/bars"), "/home/x"));
        assertEquals(Path.of("/home/x/.signal-bot/history"), HistoryStore.defaultRoot(Map.of(), "/home/x"));
        assertEquals(Path.of("/home/x/.signal-bot/history"),
                HistoryStore.defaultRoot(Map.of("SIGNALBOT_DATA_DIR", "  "), "/home/x"));
    }

    @Test
    void hasNoSpringAnnotation() {
        for (Annotation a : HistoryStore.class.getAnnotations()) {
            assertFalse(a.annotationType().getName().startsWith("org.springframework"), a.toString());
        }
        assertTrue(Arrays.stream(HistoryStore.class.getAnnotations()).toList().isEmpty());
    }

    @Test
    void anAppendWithABadRawListChangesNeitherFile() throws Exception {
        HistoryStore store = store();
        store.replace("AAA", List.of(bar("2024-01-02", "10")), List.of(bar("2024-01-02", "20")));
        byte[] adjustedBefore = Files.readAllBytes(store.root().resolve("AAA.csv"));
        byte[] rawBefore = Files.readAllBytes(store.root().resolve("AAA.raw.csv"));

        assertThrows(IllegalArgumentException.class, () -> store.append("AAA",
                List.of(bar("2024-01-03", "11")),
                List.of(bar("2024-01-03", "22"), bar("2024-01-03", "23"))));

        assertTrue(Arrays.equals(adjustedBefore, Files.readAllBytes(store.root().resolve("AAA.csv"))));
        assertTrue(Arrays.equals(rawBefore, Files.readAllBytes(store.root().resolve("AAA.raw.csv"))));
        assertEquals(Optional.of(LocalDate.parse("2024-01-02")), store.lastDate("AAA"));
        assertEquals(Optional.of(LocalDate.parse("2024-01-02")), store.lastDate("AAA", Series.RAW));
    }

    @Test
    void anAppendOverADamagedRawFileChangesNeitherFile() throws Exception {
        HistoryStore store = store();
        store.replace("AAA", List.of(bar("2024-01-02", "10")), List.of(bar("2024-01-02", "20")));
        byte[] adjustedBefore = Files.readAllBytes(store.root().resolve("AAA.csv"));
        Files.writeString(store.root().resolve("AAA.raw.csv"), 
                "symbol,date,open,high,low,close,volume\nZZZ,2024-01-02,10,11,9,10,100\n");

        assertThrows(SourceFailureException.class, () -> store.append("AAA",
                List.of(bar("2024-01-03", "11")), List.of(bar("2024-01-03", "22"))));

        assertTrue(Arrays.equals(adjustedBefore, Files.readAllBytes(store.root().resolve("AAA.csv"))));
    }

    @Test
    void aReplaceWithABadRawListChangesNeitherFile() throws Exception {
        HistoryStore store = store();
        store.replace("AAA", List.of(bar("2024-01-02", "10")), List.of(bar("2024-01-02", "20")));
        byte[] adjustedBefore = Files.readAllBytes(store.root().resolve("AAA.csv"));
        byte[] rawBefore = Files.readAllBytes(store.root().resolve("AAA.raw.csv"));

        assertThrows(IllegalArgumentException.class, () -> store.replace("AAA",
                List.of(bar("2024-01-05", "12")),
                List.of(bar("2024-01-05", "24"), bar("2024-01-05", "25"))));

        assertTrue(Arrays.equals(adjustedBefore, Files.readAllBytes(store.root().resolve("AAA.csv"))));
        assertTrue(Arrays.equals(rawBefore, Files.readAllBytes(store.root().resolve("AAA.raw.csv"))));
    }
}
