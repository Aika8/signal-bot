package io.github.signalbot.application.backtest;

import io.github.signalbot.application.backtest.RunLog.Line;
import io.github.signalbot.application.lab.TimeSplits;
import io.github.signalbot.application.lab.TimeSplits.Period;
import io.github.signalbot.application.lab.TimeSplits.Split;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RunLogParametersTest {

    private static final Period PERIOD = new Period(LocalDate.of(2016, 1, 1), LocalDate.of(2025, 12, 31));
    private static final Split SPLIT = TimeSplits.holdout(PERIOD.start(), PERIOD.end(), LocalDate.of(2022, 1, 1));

    private static Line line(String parameters) {
        return new Line(LocalDate.of(2026, 12, 20), "R1", parameters, PERIOD, SPLIT, Optional.empty(),
                new BigDecimal("1000"), OptionalLong.empty(), 3, Optional.of(new BigDecimal("0.2")), "NOISE");
    }

    @Test
    void equalEntriesInDifferentInsertionOrderGiveTheSameText() {
        Map<String, String> first = new LinkedHashMap<>();
        first.put("lookback", "20");
        first.put("atrMultiple", "2");
        first.put("minVolume", "100000");
        Map<String, String> second = new LinkedHashMap<>();
        second.put("minVolume", "100000");
        second.put("lookback", "20");
        second.put("atrMultiple", "2");

        assertEquals("atrMultiple=2;lookback=20;minVolume=100000", RunLog.parameters(first));
        assertEquals(RunLog.parameters(first), RunLog.parameters(second));
    }

    @Test
    void twoOrdersOfOneMapAreOneVariant() {
        Map<String, String> first = new LinkedHashMap<>();
        first.put("b", "2");
        first.put("a", "1");
        Map<String, String> second = new LinkedHashMap<>();
        second.put("a", "1");
        second.put("b", "2");

        Line current = line(RunLog.parameters(first));
        assertEquals(1, RunLog.variants(List.of(line(RunLog.parameters(second))), "R1", current));
    }

    @Test
    void emptyMapGivesEmptyText() {
        assertEquals("", RunLog.parameters(Map.of()));
    }

    @Test
    void textSurvivesFormatAndParse() {
        String text = RunLog.parameters(Map.of("x", "1.5", "window", "10 days"));
        assertEquals("window=10 days;x=1.5", text);
        assertEquals(text, RunLog.parse(RunLog.format(line(text))).ruleParameters());
    }

    @Test
    void emptyValueIsKept() {
        assertEquals("a=;b=1", RunLog.parameters(Map.of("b", "1", "a", "")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a|b", "a;b", "a=b", "a\nb", "a\rb", "a\u2028b", " a", "a ", ""})
    void badKeyIsRefused(String key) {
        assertThrows(IllegalArgumentException.class, () -> RunLog.parameters(Map.of(key, "1")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1|2", "1;2", "1=2", "1\n2", "1\r2", "1\u0085" + "2", " 1", "1 "})
    void badValueIsRefused(String value) {
        assertThrows(IllegalArgumentException.class, () -> RunLog.parameters(Map.of("k", value)));
    }

    @Test
    void nullsAreRefused() {
        Map<String, String> nullKey = new HashMap<>();
        nullKey.put(null, "1");
        Map<String, String> nullValue = new HashMap<>();
        nullValue.put("k", null);

        assertThrows(NullPointerException.class, () -> RunLog.parameters(null));
        assertThrows(NullPointerException.class, () -> RunLog.parameters(nullKey));
        assertThrows(NullPointerException.class, () -> RunLog.parameters(nullValue));
    }
}
