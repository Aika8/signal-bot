package io.github.signalbot.application.scan;

import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D-017: every reason to reject, the inclusive bounds, the sizing on the live path and the choice per sector. */
class MarketScanRuleTest {

    private static final LocalDate LAST = LocalDate.of(2026, 12, 24);
    private static final ScanLimits LIMITS = new ScanLimits(new BigDecimal("300000000"), BigDecimal.TEN,
            new BigDecimal("2"), new BigDecimal("4"), 3);
    /** A flat fee per leg, whatever the quantity. */
    private static final BigDecimal LEG_FEE = new BigDecimal("535.25");

    private static MarketScanRule rule(String totalKzt) {
        return new MarketScanRule(LIMITS, new MarketScanRule.Account(new BigDecimal(totalKzt), new BigDecimal("500"),
                RiskLimits.defaults(), (qty, notional) -> LEG_FEE));
    }

    private static final MarketScanRule RULE = rule("1000000");

    private static ListedSecurity listed(String symbol) {
        return new ListedSecurity(symbol, symbol + " Inc. Common Stock", false, false, "N");
    }

    /** {@code count} equal bars ending on {@code last}: the ATR is exactly {@code range}. */
    private static List<DailyBar> bars(int count, LocalDate last, String close, String range, long volume) {
        BigDecimal c = new BigDecimal(close);
        BigDecimal half = new BigDecimal(range).divide(BigDecimal.TWO);
        List<DailyBar> bars = new ArrayList<>();
        for (int i = count - 1; i >= 0; i--) {
            bars.add(new DailyBar(last.minusDays(i), c, c.add(half), c.subtract(half), c, volume));
        }
        return bars;
    }

    private static ScanCandidate measure(String close, String range, long volume) {
        return RULE.measure(listed("AAA"), "AAA", bars(30, LAST, close, range, volume), LAST);
    }

    private static void assertStopped(ScanStage stage, String reasonPart, ScanCandidate candidate) {
        assertEquals(stage, candidate.stage(), candidate.reason());
        assertTrue(candidate.reason().contains(reasonPart), candidate.reason());
        assertFalse(candidate.shortlisted());
    }

    // --- bars

    @Test
    void noBarsTooFewBarsAndAStaleLastBarStopAtBars() {
        assertStopped(ScanStage.BARS, "no bars", RULE.measure(listed("A"), "A", List.of(), LAST));
        assertStopped(ScanStage.BARS, "29 daily bars, 30 needed",
                RULE.measure(listed("A"), "A", bars(29, LAST, "100", "3", 9_000_000), LAST));
        assertStopped(ScanStage.BARS, "last bar is of 2026-12-23, not 2026-12-24",
                RULE.measure(listed("A"), "A", bars(30, LAST.minusDays(1), "100", "3", 9_000_000), LAST));
    }

    // --- price

    @Test
    void priceOfExactlyTenPassesAndACentLessDoesNot() {
        assertEquals(ScanStage.SECTOR, measure("10.00", "0.30", 100_000_000).stage());
        assertStopped(ScanStage.PRICE, "price 9.99 USD < 10", measure("9.99", "0.30", 100_000_000));
    }

    // --- turnover

    @Test
    void turnoverOfExactlyThreeHundredMillionPassesAndOneShareLessDoesNot() {
        assertEquals(ScanStage.SECTOR, measure("100", "3", 3_000_000).stage());
        ScanCandidate below = measure("100", "3", 2_999_999);
        assertStopped(ScanStage.TURNOVER, "turnover 299.9 M USD a day < 300.0 M", below);
        assertNull(below.atr());
    }

    @Test
    void turnoverIsTheMeanOfTheLastTwentySessionsOnly() {
        List<DailyBar> bars = new ArrayList<>(bars(30, LAST, "100", "3", 3_000_000));
        for (int i = 0; i < 10; i++) {
            DailyBar b = bars.get(i);
            bars.set(i, new DailyBar(b.date(), b.open(), b.high(), b.low(), b.close(), 0));
        }

        ScanCandidate candidate = RULE.measure(listed("A"), "A", bars, LAST);

        assertEquals(ScanStage.SECTOR, candidate.stage());
        assertEquals(new BigDecimal("300000000.00"), candidate.turnoverUsd());
    }

    // --- ATR%

    @Test
    void atrOfExactlyTwoAndFourPercentPassAndBeyondThemDoesNot() {
        assertEquals(new BigDecimal("2.00"), measure("100", "2", 9_000_000).atrPct());
        assertEquals(ScanStage.SECTOR, measure("100", "2", 9_000_000).stage());
        assertEquals(ScanStage.SECTOR, measure("100", "4", 9_000_000).stage());
        assertStopped(ScanStage.ATR, "ATR 1.98 % is outside 2-4 %", measure("100", "1.98", 9_000_000));
        assertStopped(ScanStage.ATR, "ATR 4.02 % is outside 2-4 %", measure("100", "4.02", 9_000_000));
    }

    // --- one share fits 1R

    @Test
    void theQuantityIsWhatTheLiveSizingBuysAtTwoAtr() {
        // 1R = 10,000 KZT; stop 6 USD below = 3,000 KZT a share; fees 1,070.50 a round trip: floor(8,929.5 / 3,000)
        ScanCandidate candidate = measure("100", "3", 9_000_000);

        assertEquals(2L, candidate.quantity());
        assertEquals(new BigDecimal("4070.50"), candidate.oneShareRiskKzt());
        assertEquals(0, candidate.atr().compareTo(new BigDecimal("3")));
    }

    @Test
    void aShareTheFeesPushOverOneRDoesNotFit() {
        // stop 18 USD below = 9,000 KZT: under 1R alone, over it with 1,070.50 of fees
        ScanCandidate candidate = measure("450", "9", 9_000_000);

        assertStopped(ScanStage.ONE_SHARE, "one share risks 10070.5 KZT with fees, 1R is 10000 KZT", candidate);
        assertEquals(0L, candidate.quantity());
        // the same share fits a larger wallet
        assertEquals(ScanStage.SECTOR, rule("1100000")
                .measure(listed("A"), "A", bars(30, LAST, "450", "9", 9_000_000), LAST).stage());
    }

    @Test
    void aShareOverTheConcentrationCapDoesNotFit() {
        // 700 USD = 350,000 KZT, over 30 % of 1,000,000; 2 % ATR needs a stop 28 USD below
        MarketScanRule noFees = new MarketScanRule(LIMITS, new MarketScanRule.Account(new BigDecimal("1000000"),
                new BigDecimal("500"), new RiskLimits(2, java.time.Duration.ofHours(24), new BigDecimal("0.30"), 5,
                new BigDecimal("0.03"), new BigDecimal("0.02"), new BigDecimal("0.02")),
                (qty, notional) -> BigDecimal.ZERO));

        assertStopped(ScanStage.ONE_SHARE, "concentration cap",
                noFees.measure(listed("A"), "A", bars(30, LAST, "700", "14", 9_000_000), LAST));
    }

    // --- sector, company, top of sector

    private static ScanCandidate passed(String symbol, long volume) {
        ScanCandidate candidate = RULE.measure(listed(symbol), symbol, bars(30, LAST, "100", "3", volume), LAST);
        assertEquals(ScanStage.SECTOR, candidate.stage());
        return candidate;
    }

    private static CompanyProfile profile(String symbol, String name, String industry) {
        return new CompanyProfile(symbol, name, industry, "US");
    }

    private static Map<String, ScanCandidate> bySymbol(List<ScanCandidate> candidates) {
        return candidates.stream().collect(Collectors.toMap(ScanCandidate::symbol, c -> c));
    }

    @Test
    void anUnknownSectorAndAMissingProfileAreRejectedWithTheLabel() {
        Map<String, ScanCandidate> result = bySymbol(RULE.select(
                List.of(passed("AAA", 9_000_000), passed("BBB", 8_000_000), passed("CCC", 7_000_000)),
                Map.of("AAA", profile("AAA", "Aaa Inc", "Space Tourism"), "BBB", profile("BBB", "Bbb Inc", ""))));

        assertStopped(ScanStage.SECTOR, "unknown sector: Space Tourism", result.get("AAA"));
        assertStopped(ScanStage.SECTOR, "unknown sector: (none given)", result.get("BBB"));
        assertStopped(ScanStage.SECTOR, "no company profile", result.get("CCC"));
    }

    @Test
    void ofTwoShareClassesOnlyTheOneWithTheLargerTurnoverStays() {
        List<ScanCandidate> result = RULE.select(List.of(passed("GOOG", 8_000_000), passed("GOOGL", 9_000_000)),
                Map.of("GOOG", profile("GOOG", "Alphabet Inc.", "Media"),
                        "GOOGL", profile("GOOGL", "Alphabet Inc Class A", "Media")));

        assertEquals("GOOGL", result.get(0).symbol());
        assertTrue(result.get(0).shortlisted());
        assertStopped(ScanStage.COMPANY, "same company as GOOGL", result.get(1));
    }

    @Test
    void theTopThreeOfASectorGoOnAndASecondListingTakesNoPlace() {
        List<ScanCandidate> input = new ArrayList<>(List.of(passed("AAA", 9_000_000), passed("AAB", 8_900_000),
                passed("BBB", 8_000_000), passed("CCC", 7_000_000), passed("DDD", 6_000_000),
                passed("EEE", 5_000_000)));
        Map<String, CompanyProfile> profiles = Map.of(
                "AAA", profile("AAA", "Aaa Inc", "Semiconductors"), "AAB", profile("AAB", "Aaa Inc", "Semiconductors"),
                "BBB", profile("BBB", "Bbb Inc", "Technology"), "CCC", profile("CCC", "Ccc Inc", "Technology"),
                "DDD", profile("DDD", "Ddd Inc", "Technology"), "EEE", profile("EEE", "Eee Inc", "Banking"));

        List<ScanCandidate> expected = RULE.select(input, profiles);
        Map<String, ScanCandidate> result = bySymbol(expected);

        assertEquals(List.of("AAA", "BBB", "CCC", "EEE"),
                expected.stream().filter(ScanCandidate::shortlisted).map(ScanCandidate::symbol).toList());
        assertStopped(ScanStage.TOP_OF_SECTOR, "no. 4 by turnover in Technology", result.get("DDD"));
        assertEquals(Sector.TECHNOLOGY, result.get("DDD").sector());
        // the input order does not matter
        Collections.reverse(input);
        assertEquals(expected, RULE.select(input, profiles));
    }

    @Test
    void equalTurnoverIsDecidedBySymbol() {
        List<ScanCandidate> input = List.of(passed("DDD", 9_000_000), passed("BBB", 9_000_000),
                passed("CCC", 9_000_000), passed("AAA", 9_000_000));
        Map<String, CompanyProfile> profiles = input.stream().collect(Collectors.toMap(ScanCandidate::symbol,
                c -> profile(c.symbol(), c.symbol() + " Inc", "Energy")));

        assertEquals(List.of("AAA", "BBB", "CCC"), RULE.select(input, profiles).stream()
                .filter(ScanCandidate::shortlisted).map(ScanCandidate::symbol).toList());
    }
}
