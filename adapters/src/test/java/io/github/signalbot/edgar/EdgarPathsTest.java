package io.github.signalbot.edgar;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EdgarPathsTest {

    @Test
    void buildsTheDocumentUrlWithoutCikZerosOrAccessionDashes() {
        assertEquals("https://www.sec.gov/Archives/edgar/data/320193/000123456726000123/form4.xml",
                EdgarPaths.document("0000320193", "0001234567-26-000123", "form4.xml"));
    }

    @Test
    void acceptsACikWithoutLeadingZeros() {
        assertEquals("https://www.sec.gov/Archives/edgar/data/320193/000123456726000123/form4.xml",
                EdgarPaths.document("320193", "0001234567-26-000123", "form4.xml"));
        assertEquals("https://www.sec.gov/Archives/edgar/data/1234567890/000123456726000123/form4.xml",
                EdgarPaths.document("1234567890", "0001234567-26-000123", "form4.xml"));
    }

    @Test
    void buildsTheDailyFormIndexUrl() {
        assertEquals("https://www.sec.gov/Archives/edgar/daily-index/2026/QTR4/form.20261203.idx",
                EdgarPaths.dailyFormIndex(LocalDate.of(2026, 12, 3)));
    }

    @Test
    void putsEachMonthInItsQuarter() {
        assertEquals("https://www.sec.gov/Archives/edgar/daily-index/2026/QTR1/form.20260102.idx",
                EdgarPaths.dailyFormIndex(LocalDate.of(2026, 1, 2)));
        assertEquals("https://www.sec.gov/Archives/edgar/daily-index/2026/QTR1/form.20260331.idx",
                EdgarPaths.dailyFormIndex(LocalDate.of(2026, 3, 31)));
        assertEquals("https://www.sec.gov/Archives/edgar/daily-index/2026/QTR2/form.20260401.idx",
                EdgarPaths.dailyFormIndex(LocalDate.of(2026, 4, 1)));
        assertEquals("https://www.sec.gov/Archives/edgar/daily-index/2026/QTR3/form.20260930.idx",
                EdgarPaths.dailyFormIndex(LocalDate.of(2026, 9, 30)));
        assertEquals("https://www.sec.gov/Archives/edgar/daily-index/2026/QTR4/form.20261001.idx",
                EdgarPaths.dailyFormIndex(LocalDate.of(2026, 10, 1)));
    }

    @Test
    void nullDateThrows() {
        assertThrows(NullPointerException.class, () -> EdgarPaths.dailyFormIndex(null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"000123456726000123", "0001234567-26-00012", "001234567-26-000123",
            "0001234567-2-000123", "0001234567_26_000123", "000123456a-26-000123", " 0001234567-26-000123",
            "0001234567-26-000123/", "0001234567-26-0001234"})
    void malformedAccessionThrows(String accession) {
        assertThrows(IllegalArgumentException.class,
                () -> EdgarPaths.document("0000320193", accession, "form4.xml"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"0000000000", "0", "00000320193", "32019a", "-320193", " 320193"})
    void malformedCikThrows(String cik) {
        assertThrows(IllegalArgumentException.class,
                () -> EdgarPaths.document(cik, "0001234567-26-000123", "form4.xml"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "../form4.xml", "a/form4.xml", "a\\form4.xml", " form4.xml"})
    void malformedDocumentThrows(String document) {
        assertThrows(IllegalArgumentException.class,
                () -> EdgarPaths.document("0000320193", "0001234567-26-000123", document));
    }

    @Test
    void buildsTheDailyFormIndexUrlWithAsciiDigitsWhateverTheDefaultLocale() {
        Locale saved = Locale.getDefault();
        try {
            for (String tag : new String[] {"ar-EG", "fa-IR", "th-TH-u-nu-thai"}) {
                Locale.setDefault(Locale.forLanguageTag(tag));
                assertEquals("https://www.sec.gov/Archives/edgar/daily-index/2026/QTR4/form.20261203.idx",
                        EdgarPaths.dailyFormIndex(LocalDate.of(2026, 12, 3)), tag);
            }
        } finally {
            Locale.setDefault(saved);
        }
    }

    @Test
    void documentNameWithDoubleDotButNoSlashThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> EdgarPaths.document("0000320193", "0001234567-26-000123", "..form4.xml"));
        assertThrows(IllegalArgumentException.class,
                () -> EdgarPaths.document("0000320193", "0001234567-26-000123", ".."));
    }
}
