package io.github.signalbot.scan;

import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.ScanProperties;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.ScanStore;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** D-017: a rate too old for a BUY gives no shortlist, and says why. */
class MarketScanStaleRateTest {

    private static final ScanProperties PROPS = new ScanProperties(new BigDecimal("300000000"), BigDecimal.TEN,
            new BigDecimal("2"), new BigDecimal("4"), 3, new BigDecimal("0.90"), new BigDecimal("0.80"), 1, 5, 90,
            URI.create("https://symbols.test/file.txt"));

    @Test
    void aStaleRateFailsTheScanBeforeAnythingIsAsked() {
        FxConverter fx = mock(FxConverter.class);
        when(fx.staleReason()).thenReturn(Optional.of("FX rate is stale: the last NBK rate is for 2026-12-20"));
        ScanMarketData market = mock(ScanMarketData.class);
        MarketScan scan = new MarketScan(market, mock(NasdaqSymbolFile.class), mock(CompanyProfiles.class),
                mock(PortfolioReader.class), fx, mock(FeeModel.class), RiskLimits.defaults(),
                PROPS, mock(ScanStore.class),
                Clock.fixed(Instant.parse("2026-12-26T07:00:00Z"), ZoneOffset.UTC));

        ScanRun run = scan.run(ScanTrigger.MANUAL, line -> { });

        assertEquals(ScanStatus.FAILED, run.status());
        assertTrue(run.reason().contains("stale"), run.reason());
        verifyNoInteractions(market);
    }
}
