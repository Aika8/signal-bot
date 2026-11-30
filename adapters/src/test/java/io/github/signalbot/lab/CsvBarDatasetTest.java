package io.github.signalbot.lab;

import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.math.BigDecimal;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CsvBarDatasetTest {

    private static final String HEADER = "symbol,date,open,high,low,close,volume\n";

    private static Path fixture() throws URISyntaxException {
        return Path.of(CsvBarDatasetTest.class.getResource("/lab/three-symbols.csv").toURI());
    }

    private static CsvBarDataset parse(String text) {
        return CsvBarDataset.read(new StringReader(text), "test");
    }

    @Test
    void loadsBarsPerSymbolOldestFirst() throws Exception {
        CsvBarDataset data = CsvBarDataset.read(fixture());

        assertEquals(List.of("AAA", "BBB", "CCC"), data.symbols());
        assertEquals(6, data.bars("AAA").size());
        assertEquals(6, data.bars("BBB").size());
        for (String symbol : data.symbols()) {
            List<DailyBar> bars = data.bars(symbol);
            for (int i = 1; i < bars.size(); i++) {
                assertTrue(bars.get(i).date().isAfter(bars.get(i - 1).date()), symbol + " not oldest first");
            }
        }
        DailyBar first = data.bars("AAA").get(0);
        assertEquals(new DailyBar(LocalDate.of(2024, 1, 2), new BigDecimal("10.00"), new BigDecimal("10.50"),
                new BigDecimal("9.80"), new BigDecimal("10.20"), 100_000), first);
        assertEquals(LocalDate.of(2024, 1, 9), data.bars("BBB").get(5).date());
    }

    @Test
    void aSymbolThatStopsTradingHasFewerBars() throws Exception {
        CsvBarDataset data = CsvBarDataset.read(fixture());

        assertEquals(3, data.bars("CCC").size());
        assertEquals(Optional.of(LocalDate.of(2024, 1, 4)), data.lastDate("CCC"));
        assertEquals(Optional.of(LocalDate.of(2024, 1, 9)), data.lastDate("AAA"));
        assertEquals(new BigDecimal("4.55"), data.bars("CCC").get(2).close());
    }

    @Test
    void unknownSymbolIsEmpty() throws Exception {
        CsvBarDataset data = CsvBarDataset.read(fixture());

        assertEquals(List.of(), data.bars("ZZZ"));
        assertEquals(Optional.empty(), data.lastDate("ZZZ"));
    }

    @Test
    void headerOnlyIsAnEmptyDataset() {
        CsvBarDataset data = parse("# nothing yet\n" + HEADER);

        assertEquals(List.of(), data.symbols());
    }

    @Test
    void badNumberThrowsNamingTheLine() {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parse(HEADER
                + "AAA,2024-01-02,10.00,10.50,9.80,10.20,100\n"
                + "AAA,2024-01-03,10.20,abc,10.00,10.40,110\n"));

        assertTrue(e.getMessage().contains("line 3"), e.getMessage());
        assertTrue(e.getMessage().contains("high"), e.getMessage());
    }

    @Test
    void badVolumeThrowsNamingTheLine() {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parse(HEADER
                + "AAA,2024-01-02,10.00,10.50,9.80,10.20,1.5\n"));

        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
    }

    @Test
    void highBelowLowThrowsNamingTheLine() {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parse(HEADER
                + "AAA,2024-01-02,10.00,10.50,9.80,10.20,100\n"
                + "\n"
                + "BBB,2024-01-02,10.00,9.00,11.00,10.00,100\n"));

        assertTrue(e.getMessage().contains("line 4"), e.getMessage());
        assertTrue(e.getMessage().contains("BBB"), e.getMessage());
    }

    @Test
    void unsortedDateThrowsNamingTheLine() {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parse(HEADER
                + "AAA,2024-01-03,10.00,10.50,9.80,10.20,100\n"
                + "BBB,2024-01-02,10.00,10.50,9.80,10.20,100\n"
                + "AAA,2024-01-02,10.00,10.50,9.80,10.20,100\n"));

        assertTrue(e.getMessage().contains("line 4"), e.getMessage());
        assertTrue(e.getMessage().contains("AAA"), e.getMessage());
    }

    @Test
    void duplicateDateThrows() {
        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parse(HEADER
                + "AAA,2024-01-02,10.00,10.50,9.80,10.20,100\n"
                + "AAA,2024-01-02,10.00,10.50,9.80,10.20,100\n"));

        assertTrue(e.getMessage().contains("line 3"), e.getMessage());
    }

    @Test
    void badDateAndWrongFieldCountThrow() {
        SourceFailureException date = assertThrows(SourceFailureException.class, () -> parse(HEADER
                + "AAA,2024-13-02,10.00,10.50,9.80,10.20,100\n"));
        SourceFailureException fields = assertThrows(SourceFailureException.class, () -> parse(HEADER
                + "AAA,2024-01-02,10.00,10.50,9.80,10.20\n"));

        assertTrue(date.getMessage().contains("line 2"), date.getMessage());
        assertTrue(fields.getMessage().contains("line 2"), fields.getMessage());
    }

    @Test
    void missingOrWrongHeaderThrows() {
        assertThrows(SourceFailureException.class, () -> parse(""));
        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> parse("date,symbol,open,high,low,close,volume\n"));

        assertTrue(e.getMessage().contains("line 1"), e.getMessage());
    }

    @Test
    void unreadableFileThrows(@TempDir Path dir) {
        Path missing = dir.resolve("missing.csv");

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> CsvBarDataset.read(missing));

        assertEquals("lab/csv:missing.csv", e.source());
    }

    @Test
    void readsAFileWrittenToDisk(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("bars.csv");
        Files.writeString(file, HEADER + "AAA,2024-01-02,10.00,10.50,9.80,10.20,100\n");

        assertEquals(1, CsvBarDataset.read(file).bars("AAA").size());
    }
}
