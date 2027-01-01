package io.github.signalbot.scan;

import io.github.signalbot.application.scan.ListingClass;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.application.scan.ScanStage;
import io.github.signalbot.application.scan.Sector;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** D-017: what the operator reads after a scan. */
class ScanMessageTest {

    private static ScanCandidate candidate(String symbol, Sector sector, String turnover, long quantity,
                                           ScanStage stage, String reason) {
        return new ScanCandidate(symbol, symbol + " Inc", "N", sector, new BigDecimal("187.2"),
                new BigDecimal(turnover), new BigDecimal("5.8"), new BigDecimal("3.10"), new BigDecimal("7000"),
                quantity, stage, reason);
    }

    @Test
    void countsPerStageUnknownLabelsAndTheShortlistBySector() {
        ScanRun.Result result = new ScanRun.Result(LocalDate.of(2026, 12, 24), new BigDecimal("1000000"),
                new BigDecimal("10000"), new BigDecimal("500"), new BigDecimal("690"), 7,
                Map.of(ListingClass.ETF, 2, ListingClass.DEPOSITARY_RECEIPT, 1),
                List.of(candidate("NVDA", Sector.TECHNOLOGY, "32140000000", 2, ScanStage.SHORTLISTED, "no. 1"),
                        candidate("AMD", Sector.TECHNOLOGY, "812400000", 1, ScanStage.SHORTLISTED, "no. 2"),
                        candidate("XOM", Sector.ENERGY, "1950000000", 3, ScanStage.SHORTLISTED, "no. 1"),
                        candidate("ODD", null, "400000000", 1, ScanStage.SECTOR, "unknown sector: Space Tourism")));

        String text = ScanMessage.format(new ScanRun("k", ScanTrigger.CRON, Instant.EPOCH, Instant.EPOCH,
                ScanStatus.DONE, null, result));

        assertThat(text).isEqualTo("""
                Market scan, close of 2026-12-24
                7 listed symbols, 4 common stocks

                Stopped at:
                - not a common stock: 3 (ETF 2, depositary receipt (ADR/ADS) 1)
                - no usable daily bars: 0
                - price too low: 0
                - turnover too low: 0
                - ATR% out of range: 0
                - one share does not fit 1R: 0
                - sector unknown: 1
                - second listing of a company: 0
                - below the top of its sector: 0

                Without a sector: ODD (unknown sector: Space Tourism)

                Shortlist: 3

                Technology
                NVDA 187.20 USD, ATR 3.10 %, 32.1 B USD/day, 2 shares
                AMD 187.20 USD, ATR 3.10 %, 812 M USD/day, 1 share

                Energy
                XOM 187.20 USD, ATR 3.10 %, 2.0 B USD/day, 3 shares""");
    }

    @Test
    void aFailedScanSaysWhyAndThatThereIsNoShortlist() {
        assertThat(ScanMessage.format(new ScanRun("k", ScanTrigger.CRON, Instant.EPOCH, Instant.EPOCH,
                ScanStatus.FAILED, "partial data", null)))
                .isEqualTo("Market scan FAILED: partial data\nNo shortlist was made.");
    }
}
