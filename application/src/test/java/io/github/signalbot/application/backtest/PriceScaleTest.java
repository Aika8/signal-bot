package io.github.signalbot.application.backtest;

import io.github.signalbot.domain.model.DailyBar;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** BT-034: levels and share counts on the raw scale, rules on the adjusted one (D-010 §4). */
class PriceScaleTest {

    private static final LocalDate MON = LocalDate.of(2026, 11, 2);
    private static final LocalDate TUE = MON.plusDays(1);   // last day before a 2-for-1 split
    private static final LocalDate WED = MON.plusDays(2);   // first day after it
    private static final LocalDate THU = MON.plusDays(3);

    private static DailyBar bar(LocalDate date, String close) {
        BigDecimal c = new BigDecimal(close);
        return new DailyBar(date, c, c, c, c, 1000);
    }

    // adjusted for the split: the history before WED is halved
    private final List<DailyBar> adjusted = List.of(
            bar(MON, "50"), bar(TUE, "51"), bar(WED, "52"), bar(THU, "53"));
    private final List<DailyBar> raw = List.of(
            bar(MON, "100"), bar(TUE, "102"), bar(WED, "52"), bar(THU, "53"));
    private final PriceScale scale = new PriceScale(adjusted, raw);

    private static void assertSameValue(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    @Test
    void scaleIsRawCloseOverAdjustedCloseOfThatDay() {
        assertSameValue("2", scale.scale(MON));
        assertSameValue("2", scale.scale(TUE));
        assertSameValue("1", scale.scale(WED));
        assertSameValue("1", scale.scale(THU));
    }

    @Test
    void rawPriceHalvesAcrossATwoForOneSplit() {
        assertSameValue("102", scale.raw(new BigDecimal("51"), TUE));
        assertSameValue("52", scale.raw(new BigDecimal("52"), WED));
        // the same adjusted level is worth half as much raw after the split
        assertSameValue("10", scale.raw(new BigDecimal("5"), TUE));
        assertSameValue("5", scale.raw(new BigDecimal("5"), WED));
    }

    @Test
    void sharesBoughtBeforeATwoForOneSplitDouble() {
        assertEquals(200L, scale.shares(100, TUE, WED));
        assertEquals(200L, scale.shares(100, MON, THU));
        assertEquals(100L, scale.shares(100, MON, TUE));
        assertEquals(100L, scale.shares(100, WED, THU));
        assertEquals(100L, scale.shares(100, TUE, TUE));
    }

    @Test
    void aRoundedAdjustedCloseDoesNotLoseAShare() {
        // provider rounds the adjusted close of 101.01 / 2 = 50.505 up to 50.51
        PriceScale rounded = new PriceScale(
                List.of(bar(TUE, "50.51"), bar(WED, "50")),
                List.of(bar(TUE, "101.01"), bar(WED, "50")));
        assertEquals(200L, rounded.shares(100, TUE, WED));
    }

    @Test
    void aDayMissingFromEitherSeriesThrows() {
        PriceScale gaps = new PriceScale(
                List.of(bar(MON, "50"), bar(WED, "52")),
                List.of(bar(MON, "100"), bar(TUE, "102"), bar(THU, "53")));
        assertThrows(IllegalArgumentException.class, () -> gaps.scale(TUE));     // no adjusted bar
        assertThrows(IllegalArgumentException.class, () -> gaps.scale(WED));     // no raw bar
        assertThrows(IllegalArgumentException.class, () -> gaps.raw(BigDecimal.ONE, THU));
        assertThrows(IllegalArgumentException.class, () -> gaps.shares(10, MON, WED));
        assertThrows(IllegalArgumentException.class, () -> gaps.shares(10, TUE, THU));
    }

    @Test
    void scaleNeverReadsADayAfterTheOneAsked() {
        // the future bars are replaced by a zero close; anything that read them would throw or change
        List<DailyBar> adjustedPoisoned = new ArrayList<>(adjusted.subList(0, 2));
        adjustedPoisoned.add(bar(WED, "0"));
        adjustedPoisoned.add(bar(THU, "999"));
        List<DailyBar> rawPoisoned = new ArrayList<>(raw.subList(0, 2));
        rawPoisoned.add(bar(WED, "0"));
        rawPoisoned.add(bar(THU, "1"));
        PriceScale poisoned = new PriceScale(adjustedPoisoned, rawPoisoned);

        assertSameValue("2", poisoned.scale(TUE));
        assertSameValue("102", poisoned.raw(new BigDecimal("51"), TUE));
        assertEquals(100L, poisoned.shares(100, MON, TUE));
        assertTrue(scale.scale(TUE).compareTo(poisoned.scale(TUE)) == 0);
    }

    @Test
    void aDayBeforeTheEntryOrNegativeSharesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> scale.shares(100, WED, TUE));
        assertThrows(IllegalArgumentException.class, () -> scale.shares(-1, MON, TUE));
    }

    @Test
    void aZeroAdjustedCloseIsRefused() {
        PriceScale zero = new PriceScale(List.of(bar(MON, "0")), List.of(bar(MON, "0")));
        assertThrows(IllegalStateException.class, () -> zero.scale(MON));
    }
}
