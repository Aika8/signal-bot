package io.github.signalbot.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlpacaClockMapperTest {

    private final ObjectMapper om = new ObjectMapper();
    private final AlpacaClockMapper mapper = new AlpacaClockMapper();

    private JsonNode fixture() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/alpaca/clock.json")) {
            return om.readTree(in);
        }
    }

    @Test
    void mapsFixtureWithOffsetToInstants() throws Exception {
        JsonNode root = fixture();
        assertTrue(mapper.isOpen(root));
        assertEquals(Instant.parse("2026-12-14T14:30:00Z"), mapper.nextOpen(root));
        assertEquals(Instant.parse("2026-12-11T21:00:00Z"), mapper.nextClose(root));
    }

    @Test
    void mapsClosedMarket() throws Exception {
        JsonNode root = om.readTree("{\"is_open\":false,\"next_open\":\"2026-12-14T09:30:00-05:00\","
                + "\"next_close\":\"2026-12-14T16:00:00-05:00\"}");
        assertFalse(mapper.isOpen(root));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"is_open\":true}", "{\"is_open\":true,\"next_open\":\"\"}",
            "{\"is_open\":true,\"next_open\":\"   \"}", "{\"is_open\":true,\"next_open\":null}",
            "{\"is_open\":true,\"next_open\":\"tomorrow\"}"})
    void missingBlankOrMalformedNextOpenThrows(String json) throws Exception {
        JsonNode root = om.readTree(json);
        assertThrows(SourceFailureException.class, () -> mapper.nextOpen(root));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"is_open\":true}", "{\"is_open\":true,\"next_close\":\"\"}",
            "{\"is_open\":true,\"next_close\":\"   \"}", "{\"is_open\":true,\"next_close\":null}",
            "{\"is_open\":true,\"next_close\":\"2026-12-11 16:00\"}"})
    void missingBlankOrMalformedNextCloseThrows(String json) throws Exception {
        JsonNode root = om.readTree(json);
        assertThrows(SourceFailureException.class, () -> mapper.nextClose(root));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"next_open\":\"2026-12-14T09:30:00-05:00\"}", "{\"is_open\":null}",
            "{\"is_open\":\"true\"}"})
    void missingOrNonBooleanIsOpenThrows(String json) throws Exception {
        JsonNode root = om.readTree(json);
        assertThrows(SourceFailureException.class, () -> mapper.isOpen(root));
    }

    @Test
    void nonObjectResponseThrows() throws Exception {
        assertThrows(SourceFailureException.class, () -> mapper.isOpen(null));
        JsonNode array = om.readTree("[]");
        assertThrows(SourceFailureException.class, () -> mapper.nextOpen(array));
    }
}
