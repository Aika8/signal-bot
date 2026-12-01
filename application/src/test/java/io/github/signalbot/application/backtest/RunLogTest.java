package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.RunLog.Line;
import io.github.signalbot.application.lab.TimeSplits;
import io.github.signalbot.application.lab.TimeSplits.Period;
import io.github.signalbot.application.lab.TimeSplits.Split;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunLogTest {

    private static final Period PERIOD = new Period(LocalDate.of(2016, 1, 1), LocalDate.of(2025, 12, 31));
    private static final Split SPLIT = TimeSplits.holdout(PERIOD.start(), PERIOD.end(), LocalDate.of(2022, 1, 1));

    private static Line r1(String params, BigDecimal equity, long seed, int n, String e, String status) {
        return new Line(LocalDate.of(2026, 11, 29), "R1", params, PERIOD, SPLIT, Optional.empty(), equity,
                OptionalLong.of(seed), n, e == null ? Optional.empty() : Optional.of(new BigDecimal(e)), status);
    }

    private static Line r1(String params) {
        return r1(params, new BigDecimal("1000000"), 42, 57, "0.31", "NOISE");
    }

    @Test
    void formatsToOneMarkdownRow() {
        Line line = new Line(LocalDate.of(2026, 11, 29), "R3", "atr%=2..4;adv=5M", PERIOD, SPLIT,
                Optional.of(new BigDecimal("50.00")), new BigDecimal("1000000.50"), OptionalLong.empty(), 57,
                Optional.of(new BigDecimal("-0.120")), "CANDIDATE");

        assertEquals("| 2026-11-29 | R3 | atr%=2..4;adv=5M | 2016-01-01..2025-12-31 "
                + "| 2016-01-01..2021-12-31 / 2022-01-01..2025-12-31 | 50.00 | 1000000.50 | - | 57 | -0.120 "
                + "| CANDIDATE |", RunLog.format(line));
    }

    @Test
    void rowParsesBackToTheSameLine() {
        List<Line> cases = List.of(
                r1("lookback=20;rank=60"),
                r1("", new BigDecimal("12.3400"), -7, 0, null, "NOISE"),
                new Line(LocalDate.of(2026, 1, 2), "R3", "x", PERIOD, SPLIT, Optional.of(new BigDecimal("50.00")),
                        new BigDecimal("1E+6"), OptionalLong.empty(), 31, Optional.of(new BigDecimal("0.5")),
                        "VERIFIED"));
        for (Line line : cases) {
            String row = RunLog.format(line);
            assertTrue(!row.contains("\n"), row);
            assertEquals(line, RunLog.parse(row), row);
        }
    }

    @Test
    void headerAndSeparatorHaveTheColumnCountOfARow() {
        long rowBars = RunLog.format(r1("a")).chars().filter(c -> c == '|').count();
        assertEquals(rowBars, RunLog.HEADER.chars().filter(c -> c == '|').count());
        assertEquals(rowBars, RunLog.SEPARATOR.chars().filter(c -> c == '|').count());
    }

    @Test
    void parseAllSkipsHeadingsHeaderAndSeparator() {
        Line a = r1("a");
        Line b = r1("b");
        List<String> file = List.of("# Backtest runs", "", RunLog.HEADER, RunLog.SEPARATOR,
                RunLog.format(a), "  " + RunLog.format(b) + "  ", "");

        assertEquals(List.of(a, b), RunLog.parseAll(file));
    }

    @Test
    void malformedLineIsRefusedWithItsNumber() {
        List<String> file = List.of(RunLog.HEADER, RunLog.SEPARATOR, RunLog.format(r1("a")),
                "| 2026-11-29 | R1 | a | not a period | x | - | 1 | - | 0 | - | NOISE |");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> RunLog.parseAll(file));
        assertTrue(e.getMessage().startsWith("line 4:"), e.getMessage());
    }

    @Test
    void malformedRowsAreRefused() {
        String good = RunLog.format(r1("a"));
        List<String> bad = List.of(
                "R1 a b",
                "| 2026-11-29 | R1 | a |",
                good.replace("2026-11-29", "2026-13-01"),
                good.replace("1000000", "lots"),
                good.replace("| 57 |", "| -1 |"),
                good.replace("| 0.31 |", "| - |"),
                good.replace("NOISE", "GREAT"),
                good.replace("1000000", "0"),
                good.replace("2016-01-01..2021-12-31 / ", ""));
        for (String row : bad) {
            assertThrows(IllegalArgumentException.class, () -> RunLog.parse(row), row);
        }
    }

    @Test
    void firstRunCountsOne() {
        assertEquals(1, RunLog.variants(List.of(), "R1", r1("a")));
    }

    @Test
    void rerunningTheSameVariantDoesNotRaiseTheCount() {
        Line first = r1("a");
        Line again = r1("a", new BigDecimal("1000000.00"), 7, 60, "0.10", "CANDIDATE");

        assertEquals(1, RunLog.variants(List.of(first), "R1", again));
        assertEquals(1, RunLog.variants(List.of(first, first, again), "R1", first));
    }

    @Test
    void seedIsNotPartOfTheVariant() {
        assertEquals(1, RunLog.variants(List.of(r1("a", new BigDecimal("1000000"), 1, 57, "0.31", "NOISE")), "R1",
                r1("a", new BigDecimal("1000000"), 2, 57, "0.31", "NOISE")));
    }

    @Test
    void eachCountedFieldMakesANewVariant() {
        Line base = r1("a");
        Period otherPeriod = new Period(LocalDate.of(2015, 1, 1), PERIOD.end());
        Split otherSplit = TimeSplits.holdout(PERIOD.start(), PERIOD.end(), LocalDate.of(2023, 1, 1));
        List<Line> others = List.of(
                r1("b"),
                new Line(base.date(), "R1", "a", otherPeriod, SPLIT, Optional.empty(), base.equity(), base.seed(),
                        base.n(), base.expectancy(), base.status()),
                new Line(base.date(), "R1", "a", PERIOD, otherSplit, Optional.empty(), base.equity(), base.seed(),
                        base.n(), base.expectancy(), base.status()),
                new Line(base.date(), "R1", "a", PERIOD, SPLIT, Optional.of(BigDecimal.TEN), base.equity(),
                        base.seed(), base.n(), base.expectancy(), base.status()),
                r1("a", new BigDecimal("2000000"), 42, 57, "0.31", "NOISE"));

        assertEquals(others.size() + 1, RunLog.variants(others, "R1", base));
    }

    @Test
    void otherRulesDoNotCount() {
        Line r2 = new Line(LocalDate.of(2026, 11, 29), "R2", "b", PERIOD, SPLIT, Optional.empty(),
                BigDecimal.ONE, OptionalLong.empty(), 0, Optional.empty(), "NOISE");

        assertEquals(1, RunLog.variants(List.of(r2), "R1", r1("a")));
        assertThrows(IllegalArgumentException.class, () -> RunLog.variants(List.of(), "R2", r1("a")));
    }

    @Test
    void countsVariantsReadBackFromAFile() {
        List<String> file = List.of(RunLog.HEADER, RunLog.SEPARATOR,
                RunLog.format(r1("a")), RunLog.format(r1("b")), RunLog.format(r1("a")));

        assertEquals(2, RunLog.variants(RunLog.parseAll(file), "R1", r1("b")));
        assertEquals(3, RunLog.variants(RunLog.parseAll(file), "R1", r1("c")));
    }
}
