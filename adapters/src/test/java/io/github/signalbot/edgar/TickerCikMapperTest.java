package io.github.signalbot.edgar;

import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickerCikMapperTest {

    private static String fixture(String name) throws IOException {
        try (InputStream in = TickerCikMapperTest.class.getResourceAsStream("/edgar/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void mapsTickersToTenDigitZeroPaddedCiks() throws IOException {
        TickerCikMapper mapper = TickerCikMapper.fromJson(fixture("company_tickers.json"));

        assertEquals(Optional.of("0009900001"), mapper.cik("AAA"));
        assertEquals(Optional.of("0009900002"), mapper.cik("BBB"));
        assertEquals(Optional.of("1234567890"), mapper.cik("CCC.B"));
        assertEquals(3, mapper.size(), "the same ticker with the same CIK twice is kept once");
    }

    @Test
    void matchesTickersCaseInsensitively() throws IOException {
        TickerCikMapper mapper = TickerCikMapper.fromJson(fixture("company_tickers.json"));

        assertEquals(Optional.of("0009900001"), mapper.cik("aaa"));
        assertEquals(Optional.of("0009900002"), mapper.cik("bbb"));
        assertEquals(Optional.of("0009900002"), mapper.cik("BbB"));
        assertEquals(Optional.of("1234567890"), mapper.cik("ccc.b"));
    }

    @Test
    void unknownTickerGivesEmpty() throws IOException {
        TickerCikMapper mapper = TickerCikMapper.fromJson(fixture("company_tickers.json"));

        assertTrue(mapper.cik("ZZZ").isEmpty());
        assertTrue(mapper.cik("").isEmpty());
        assertTrue(mapper.cik(null).isEmpty());
    }

    @Test
    void duplicateTickerWithTwoCiksThrows() throws IOException {
        String json = fixture("company_tickers-duplicate.json");

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> TickerCikMapper.fromJson(json));
        assertEquals("edgar", e.source());
        assertTrue(e.getMessage().contains("DUP"), e.getMessage());
        assertTrue(e.getMessage().contains("0009900001") && e.getMessage().contains("0009900009"), e.getMessage());
    }

    @Test
    void emptyObjectMeansNoCompanies() {
        TickerCikMapper mapper = TickerCikMapper.fromJson("{}");

        assertEquals(0, mapper.size());
        assertTrue(mapper.cik("AAA").isEmpty());
    }

    @Test
    void cikGivenAsStringIsAccepted() {
        TickerCikMapper mapper = TickerCikMapper.fromJson("{\"0\": {\"cik_str\": \"42\", \"ticker\": \"QQQX\"}}");

        assertEquals(Optional.of("0000000042"), mapper.cik("qqqx"));
    }

    @Test
    void malformedFileThrows() {
        String[] bad = {
                "",
                "not json",
                "[]",
                "{\"0\": 5}",
                "{\"0\": {\"cik_str\": 9900001}}",
                "{\"0\": {\"cik_str\": 9900001, \"ticker\": \"\"}}",
                "{\"0\": {\"ticker\": \"AAA\"}}",
                "{\"0\": {\"cik_str\": -1, \"ticker\": \"AAA\"}}",
                "{\"0\": {\"cik_str\": 0, \"ticker\": \"AAA\"}}",
                "{\"0\": {\"cik_str\": 12345678901, \"ticker\": \"AAA\"}}",
                "{\"0\": {\"cik_str\": 1.5, \"ticker\": \"AAA\"}}",
        };
        for (String json : bad) {
            SourceFailureException e = assertThrows(SourceFailureException.class,
                    () -> TickerCikMapper.fromJson(json), json);
            assertEquals("edgar", e.source(), json);
        }
    }
}
