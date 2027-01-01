package io.github.signalbot.config;

import io.github.signalbot.scan.ScanConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** D-017: a scan configuration that makes no sense stops the start and names the property. */
class ScanPropertiesValidationTest {

    private static final URI FILE = URI.create("https://symbols.test/file.txt");

    private static ScanProperties props(String minAtr, String returned, String fresh, int listings, URI url) {
        return new ScanProperties(new BigDecimal("300000000"), BigDecimal.TEN, new BigDecimal(minAtr),
                new BigDecimal("4"), 3, new BigDecimal(returned), new BigDecimal(fresh), listings, 1, 90, url);
    }

    @Test
    void namesTheBadProperty() {
        assertThatCode(() -> props("2", "0.9", "1", 1, FILE)).doesNotThrowAnyException();
        assertThatThrownBy(() -> props("5", "0.9", "0.8", 1, FILE)).hasMessageContaining("signalbot.scan.min-atr-pct");
        assertThatThrownBy(() -> props("2", "1.1", "0.8", 1, FILE))
                .hasMessageContaining("signalbot.scan.min-returned-share");
        assertThatThrownBy(() -> props("2", "0.9", "0", 1, FILE))
                .hasMessageContaining("signalbot.scan.min-fresh-share");
        assertThatThrownBy(() -> props("2", "0.9", "0.8", 0, FILE)).hasMessageContaining("signalbot.scan.min-listings");
        assertThatThrownBy(() -> props("2", "0.9", "0.8", 1, URI.create("file.txt")))
                .hasMessageContaining("signalbot.scan.symbol-file-url");
    }

    @Test
    void theScanDoesNotStartWithoutItsSources() {
        AlpacaProperties alpaca =
                new AlpacaProperties(true, "", "", "https://d.test", "wss://s.test", "https://t.test");
        FinnhubProperties off = new FinnhubProperties(false, "", "https://f.test");
        FinnhubProperties on = new FinnhubProperties(true, "", "https://f.test");

        assertThatCode(() -> new ScanConfig(alpaca, on)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new ScanConfig(alpaca, off)).hasMessageContaining("FINNHUB_ENABLED=true");
    }
}
