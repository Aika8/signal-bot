package io.github.signalbot.decision;

import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.NewsItem;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * SB-240: the whole Claude prompt, pinned byte for byte against {@code src/test/resources/golden/prompt-*.txt}.
 * A prompt change must come with a matching golden-file change, so it shows up as a diff in review.
 *
 * <p>Three fixed contexts: every section filled; every section empty (feeds configured, nothing to say); the
 * market-data and news feeds not configured (no snapshot, no ATR, no portfolio snapshot). The system prompt does not
 * depend on the context; it is checked once per context all the same.
 */
class ClaudePromptGoldenTest {

    private static final Instant TS = Instant.parse("2026-12-11T15:30:00Z");

    private final ClaudePromptBuilder builder = new ClaudePromptBuilder();

    private static DecisionContext full() {
        Position aapl = new Position("AAPL", "US0378331005", Venue.US, new BigDecimal("10"), new BigDecimal("10"),
                new BigDecimal("150.25"), new BigDecimal("176.40"), Ccy.USD, new BigDecimal("880000.00"),
                new BigDecimal("261.50"), new BigDecimal("0.1740"), false, true, TS);
        Position kcel = new Position("KCEL", null, Venue.KASE, new BigDecimal("200"), new BigDecimal("200"),
                new BigDecimal("2450"), new BigDecimal("2510"), Ccy.KZT, new BigDecimal("502000"),
                new BigDecimal("12000"), new BigDecimal("0.0245"), false, false, TS);
        Portfolio portfolio = new Portfolio(List.of(aapl, kcel), new BigDecimal("12500000.00"),
                Map.of(Ccy.USD, new BigDecimal("500.00")), TS);
        List<CashBalance> cash = List.of(
                new CashBalance(Ccy.USD, new BigDecimal("1200.50"), new BigDecimal("600250.00"), BigDecimal.ZERO),
                new CashBalance(Ccy.KZT, new BigDecimal("350000.00"), new BigDecimal("350000.00"), BigDecimal.ZERO));
        List<NewsItem> news = List.of(
                new NewsItem("AAPL", "Apple unveils <new> chip\nlineup", "Reuters", TS, "https://example.test/1"),
                new NewsItem("AAPL", "Analysts raise AAPL target", "Bloomberg", TS, "https://example.test/2"));
        PriceSnapshot snapshot = new PriceSnapshot("AAPL", new BigDecimal("176.40"), new BigDecimal("170.10"), TS);
        Verdict previous = new Verdict("AAPL", Action.BUY, new BigDecimal("5"), new BigDecimal("168.00"),
                new BigDecimal("161.00"), null, 0.62, "breakout", TS);
        return new DecisionContext("AAPL", "price moved 3.5% within 15m", portfolio, cash, news, snapshot, previous,
                true, new BigDecimal("3.7"));
    }

    private static DecisionContext empty() {
        Portfolio portfolio = new Portfolio(List.of(), new BigDecimal("0.00"), Map.of(), TS);
        PriceSnapshot snapshot = new PriceSnapshot("MSFT", new BigDecimal("410.00"), new BigDecimal("405.50"), TS);
        return new DecisionContext("MSFT", "news", portfolio, List.of(), List.of(), snapshot, null, true, null);
    }

    private static DecisionContext feedsDisabled() {
        return new DecisionContext("NVDA", "earnings in 2 days", null, List.of(), List.of(), null, null, false, null);
    }

    @Test
    void fullContext() {
        assertGolden("prompt-system.txt", builder.systemPrompt());
        assertGolden("prompt-user-full.txt", builder.userPrompt(full()));
    }

    @Test
    void allSectionsEmpty() {
        assertGolden("prompt-system.txt", builder.systemPrompt());
        assertGolden("prompt-user-empty.txt", builder.userPrompt(empty()));
    }

    @Test
    void feedsDisabledContext() {
        assertGolden("prompt-system.txt", builder.systemPrompt());
        assertGolden("prompt-user-feeds-disabled.txt", builder.userPrompt(feedsDisabled()));
    }

    @Test
    void firstDifferingLineIsReported() {
        String message = firstDifference("a\nb\nc\n", "a\nB\nc\n");
        assertTrue(message.contains("line 2"), message);
        assertTrue(message.contains("expected: [b]"), message);
        assertTrue(message.contains("actual:   [B]"), message);

        String shorter = firstDifference("a\nb", "a");
        assertTrue(shorter.contains("line 2"), shorter);
        assertTrue(shorter.contains("<missing>"), shorter);
    }

    private static void assertGolden(String file, String actual) {
        byte[] expected = read(file);
        byte[] actualBytes = actual.getBytes(StandardCharsets.UTF_8);
        if (!Arrays.equals(expected, actualBytes)) {
            fail(file + ": " + firstDifference(new String(expected, StandardCharsets.UTF_8), actual));
        }
        assertEquals(expected.length, actualBytes.length);
    }

    /** The first line (1-based) where the two texts differ, with both versions; trailing newlines count. */
    private static String firstDifference(String expected, String actual) {
        String[] e = expected.split("\n", -1);
        String[] a = actual.split("\n", -1);
        int n = Math.max(e.length, a.length);
        for (int i = 0; i < n; i++) {
            String el = i < e.length ? "[" + e[i] + "]" : "<missing>";
            String al = i < a.length ? "[" + a[i] + "]" : "<missing>";
            if (!el.equals(al)) {
                return "first difference at line " + (i + 1) + "\n  expected: " + el + "\n  actual:   " + al;
            }
        }
        return "texts differ only in bytes that do not survive UTF-8 decoding";
    }

    private static byte[] read(String file) {
        try (InputStream in = ClaudePromptGoldenTest.class.getResourceAsStream("/golden/" + file)) {
            assertNotNull(in, "missing golden file " + file);
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read golden file " + file, ex);
        }
    }
}
