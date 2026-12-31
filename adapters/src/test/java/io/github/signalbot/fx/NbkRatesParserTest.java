package io.github.signalbot.fx;

import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link NbkRatesParser} on a trimmed copy of the live feed of 28.12.2026 and on broken variants of it. */
class NbkRatesParserTest {

    static String fixture(String name) throws IOException {
        try (InputStream in = NbkRatesParserTest.class.getResourceAsStream("/nbk/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static FxSnapshot parse(String xml) {
        return NbkRatesParser.parse(xml.getBytes(StandardCharsets.UTF_8));
    }

    private static SourceFailureException refused(String xml) {
        return assertThrows(SourceFailureException.class, () -> parse(xml));
    }

    /** The feed with one element of the USD item replaced. */
    private static String usdWith(String element, String replacement) throws IOException {
        String xml = fixture("rates_all.xml");
        int usd = xml.indexOf("<title>USD</title>");
        int at = xml.indexOf(element, usd);
        assertTrue(usd > 0 && at > usd, element);
        return xml.substring(0, at) + replacement + xml.substring(at + element.length());
    }

    @Test
    void readsUsdAndEurWithTheBanksOwnDate() throws IOException {
        FxSnapshot rates = parse(fixture("rates_all.xml"));

        assertEquals(new BigDecimal("456.730000"), rates.rateOf(Ccy.USD));
        assertEquals(new BigDecimal("488.520000"), rates.rateOf(Ccy.EUR));
        assertEquals(LocalDate.of(2026, 12, 28), rates.date());
        assertEquals("NBK", rates.source());
    }

    @Test
    void aRateQuotedForSeveralUnitsIsDividedByThem() throws IOException {
        assertEquals(new BigDecimal("45.673000"),
                parse(usdWith("<quant>1</quant>", "<quant>10</quant>")).usdKzt());
        assertEquals(new BigDecimal("0.456730"),
                parse(usdWith("<quant>1</quant>", "<quant>1000</quant>")).usdKzt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-456.73", "456,73", "4.5673e2", "1 456.73", "n/a", "", "NaN"})
    void aRateThatIsNotAPlainPositiveNumberIsRefused(String value) throws IOException {
        SourceFailureException e = refused(
                usdWith("<description>456.73</description>", "<description>" + value + "</description>"));
        assertTrue(e.getMessage().contains("USD description"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "", "one"})
    void unitsThatAreNotAPositiveWholeNumberAreRefused(String value) throws IOException {
        refused(usdWith("<quant>1</quant>", "<quant>" + value + "</quant>"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-28", "31.02.2026", "28.12.26", ""})
    void aBadDateIsRefused(String value) throws IOException {
        refused(usdWith("<pubDate>28.12.2026</pubDate>", "<pubDate>" + value + "</pubDate>"));
    }

    @Test
    void twoDatesInOneReadingAreRefused() throws IOException {
        SourceFailureException e = refused(
                usdWith("<pubDate>28.12.2026</pubDate>", "<pubDate>27.12.2026</pubDate>"));
        assertTrue(e.getMessage().contains("2026-12-27"), e.getMessage());
    }

    @Test
    void aMissingOrRepeatedCurrencyIsRefused() throws IOException {
        assertTrue(refused(fixture("rates_all.xml").replace("<title>EUR</title>", "<title>CHF</title>"))
                .getMessage().contains("expected one EUR rate, found 0"));
        assertTrue(refused(fixture("rates_all.xml").replace("<title>AMD</title>", "<title>USD</title>"))
                .getMessage().contains("expected one USD rate, found 2"));
    }

    @Test
    void aMissingElementIsRefused() throws IOException {
        refused(usdWith("<quant>1</quant>", ""));
    }

    @Test
    void malformedEmptyOrForeignDocumentsAreRefused() throws IOException {
        String xml = fixture("rates_all.xml");
        refused(xml.substring(0, xml.length() / 2));
        refused("");
        refused("<html><body>maintenance</body></html>");
        assertThrows(SourceFailureException.class, () -> NbkRatesParser.parse(null));
    }

    @Test
    void theOtherFeedOfTheBankIsNotMistakenForThisOne() throws IOException {
        // get_rates.cfm has no date per item: only a page date, which may be the asked one.
        assertTrue(refused(fixture("get_rates.xml")).getMessage().contains("rates, not rss"));
    }

    @Test
    void anExternalEntityIsRefusedNotResolved() throws IOException {
        String doctype = "<!DOCTYPE rss [<!ENTITY x SYSTEM \"file:///etc/hosts\">]>";
        String xml = usdWith("<description>456.73</description>", "<description>&x;</description>")
                .replace("<rss version", doctype + "<rss version");

        assertTrue(refused(xml).getMessage().contains("DOCTYPE"), "refused because of the DTD itself");
    }

    @Test
    void aDtdAloneIsRefused() throws IOException {
        refused(fixture("rates_all.xml").replace("<rss version", "<!DOCTYPE rss><rss version"));
    }
}
