package io.github.signalbot.trigger;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The earnings trigger window as one table: {@code from}, {@code target}, {@code max} trading days → within or not.
 * Reference week: Thu 2026-10-22, Fri 23, Sat 24, Sun 25, Mon 26, Tue 27. Holidays are ignored by design.
 */
class EarningsWindowTableTest {

    @ParameterizedTest(name = "[{index}] {4}: from {0}, target {1}, max {2} -> {3}")
    @CsvSource({
            // from,      target,     max, expected, case
            "2026-10-22, 2026-10-22,   2, true,  today",
            "2026-10-22, 2026-10-22,   0, true,  today with max 0",
            "2026-10-22, 2026-10-23,   1, true,  next trading day",
            "2026-10-22, 2026-10-23,   0, false, next trading day with max 0",
            "2026-10-23, 2026-10-26,   1, true,  Friday to Monday is one trading day",
            "2026-10-23, 2026-10-26,   0, false, Friday to Monday with max 0",
            "2026-10-22, 2026-10-26,   2, true,  Thursday to Monday is two trading days",
            "2026-10-22, 2026-10-27,   2, false, third trading day is outside max 2",
            "2026-10-22, 2026-10-27,   3, true,  third trading day is inside max 3",
            "2026-10-23, 2026-10-24,   2, false, Saturday target",
            "2026-10-22, 2026-10-25,   5, false, Sunday target",
            "2026-10-24, 2026-10-24,   0, true,  Saturday today counts as day 0",
            "2026-10-24, 2026-10-26,   1, true,  Saturday to Monday is one trading day",
            "2026-10-22, 2026-11-05,  10, true,  target 14 days out, ten trading days",
            "2026-10-22, 2026-11-05,   9, false, target 14 days out beyond max 9",
            "2026-10-22, 2026-11-06,  20, false, target 15 days out is past the horizon",
            "2026-10-22, 2026-10-21,   2, false, target the day before from",
            "2026-10-22, 2026-10-21,   0, false, target before from with max 0",
            "2026-10-22, 2025-10-22, 100, false, target a year before from",
    })
    void withinTradingDays(LocalDate from, LocalDate target, int max, boolean expected, String label) {
        assertEquals(expected, EarningsPoller.withinTradingDays(from, target, max), label);
    }
}
