package io.github.signalbot.backtest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlpacaAssetsMapperTest {

    private final ObjectMapper om = new ObjectMapper();
    private final AlpacaAssetsMapper mapper = new AlpacaAssetsMapper();

    private JsonNode fixture() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/alpaca/assets-us-equity.json")) {
            return om.readTree(in);
        }
    }

    @Test
    void keepsActiveTradableSymbolsOnListedExchangesSorted() throws Exception {
        assertEquals(List.of("AAA", "BBB", "CCC", "DDD", "EEE", "ETFX"), List.copyOf(mapper.toSymbols(fixture())));
    }

    @Test
    void excludesOtcNonTradableAndInactive() throws Exception {
        var symbols = mapper.toSymbols(fixture());
        assertFalse(symbols.contains("OTCQ"));
        assertFalse(symbols.contains("NOTR"));
        assertFalse(symbols.contains("GONE"));
    }

    @Test
    void excludesInactiveEvenWhenTradableOnAListedExchange() throws Exception {
        assertFalse(mapper.toSymbols(fixture()).contains("DORM"));
    }

    @Test
    void entryWithBlankSymbolThrows() throws Exception {
        var root = om.readTree("[{\"symbol\":\"  \",\"exchange\":\"NYSE\",\"status\":\"active\",\"tradable\":true}]");
        assertEquals("alpaca", assertThrows(SourceFailureException.class, () -> mapper.toSymbols(root)).source());
    }

    @Test
    void keepsEtfs() throws Exception {
        assertTrue(mapper.toSymbols(fixture()).contains("ETFX"));
    }

    @Test
    void exchangesAreTheDocumentedSix() {
        assertEquals(Set.of("NYSE", "NASDAQ", "ARCA", "NYSEARCA", "AMEX", "BATS"), AlpacaAssetsMapper.EXCHANGES);
    }

    @Test
    void emptyListIsNothingNotAnError() throws Exception {
        assertTrue(mapper.toSymbols(om.readTree("[]")).isEmpty());
    }

    @Test
    void entryWithoutSymbolThrows() throws Exception {
        var root = om.readTree("[{\"exchange\":\"NYSE\",\"status\":\"active\",\"tradable\":true}]");
        var e = assertThrows(SourceFailureException.class, () -> mapper.toSymbols(root));
        assertEquals("alpaca", e.source());
    }

    @Test
    void entryWithNonBooleanTradableThrows() throws Exception {
        var root = om.readTree(
                "[{\"symbol\":\"AAA\",\"exchange\":\"NYSE\",\"status\":\"active\",\"tradable\":\"yes\"}]");
        var e = assertThrows(SourceFailureException.class, () -> mapper.toSymbols(root));
        assertEquals("alpaca", e.source());
    }

    @Test
    void entryWithoutExchangeThrows() throws Exception {
        var root = om.readTree("[{\"symbol\":\"AAA\",\"status\":\"active\",\"tradable\":true}]");
        assertEquals("alpaca", assertThrows(SourceFailureException.class, () -> mapper.toSymbols(root)).source());
    }

    @Test
    void entryThatIsNotAnObjectThrows() throws Exception {
        var root = om.readTree("[\"AAA\"]");
        assertEquals("alpaca", assertThrows(SourceFailureException.class, () -> mapper.toSymbols(root)).source());
    }

    @Test
    void responseThatIsNotAnArrayThrows() throws Exception {
        var root = om.readTree("{\"message\":\"forbidden\"}");
        assertEquals("alpaca", assertThrows(SourceFailureException.class, () -> mapper.toSymbols(root)).source());
    }

    @Test
    void carriesNoSpringAnnotation() {
        assertNull(AlpacaAssetsMapper.class.getAnnotation(Component.class));
    }
}
