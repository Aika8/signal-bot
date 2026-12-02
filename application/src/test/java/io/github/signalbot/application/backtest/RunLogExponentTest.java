package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.RunLog.Line;
import io.github.signalbot.application.lab.TimeSplits;
import io.github.signalbot.application.lab.TimeSplits.Period;
import io.github.signalbot.application.lab.TimeSplits.Split;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunLogExponentTest {

    private static final Period PERIOD = new Period(LocalDate.of(2016, 1, 1), LocalDate.of(2025, 12, 31));
    private static final Split SPLIT = TimeSplits.holdout(PERIOD.start(), PERIOD.end(), LocalDate.of(2022, 1, 1));

    private static String row(String maxPrice, String equity, String e) {
        return RunLog.format(new Line(LocalDate.of(2026, 11, 29), "R3", "x", PERIOD, SPLIT,
                        Optional.of(new BigDecimal("50")), new BigDecimal("1000"), OptionalLong.empty(), 5,
                        Optional.of(new BigDecimal("0.5")), "NOISE"))
                .replace("| 50 | 1000 |", "| " + maxPrice + " | " + equity + " |")
                .replace("| 0.5 |", "| " + e + " |");
    }

    @ParameterizedTest
    @CsvSource({
            "1E+2147483647, 1000, 0.5",
            "1E+99999999, 1000, 0.5",
            "50, 1E+2147483647, 0.5",
            "50, 1E+99999999, 0.5",
            "50, 1000, 1E+2147483647",
            "50, 1000, 1E+99999999",
    })
    void hugeExponentIsRefusedWithItsLineNumber(String maxPrice, String equity, String e) {
        List<String> file = List.of("# Runs", "", RunLog.HEADER, RunLog.SEPARATOR,
                row("50", "1000", "0.5"), row(maxPrice, equity, e));

        IllegalArgumentException thrown = assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> assertThrows(IllegalArgumentException.class, () -> RunLog.parseAll(file)));

        assertTrue(thrown.getMessage().startsWith("line 6: "), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("number too large"), thrown.getMessage());
    }

    @Test
    void smallExponentStillParsesAndRoundTrips() {
        Line line = RunLog.parse(row("1E+3", "1E+3", "1E+3"));

        assertEquals(new BigDecimal("1000"), line.maxPrice().orElseThrow());
        assertEquals(new BigDecimal("1000"), line.equity());
        assertEquals(new BigDecimal("1000"), line.expectancy().orElseThrow());
        String formatted = RunLog.format(line);
        assertTrue(formatted.contains("| 1000 | 1000 |"), formatted);
        assertEquals(line, RunLog.parse(formatted));
    }
}
