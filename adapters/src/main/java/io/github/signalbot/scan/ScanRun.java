package io.github.signalbot.scan;

import io.github.signalbot.application.scan.ListingClass;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.application.scan.ScanStage;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * A finished scan.
 *
 * @param key        the run's key in {@code scan_run}
 * @param trigger    who started it
 * @param startedAt  start
 * @param finishedAt end
 * @param status     {@link ScanStatus#DONE} or {@link ScanStatus#FAILED}
 * @param reason     why it failed; {@code null} when done
 * @param result     what it found; {@code null} when it failed
 */
public record ScanRun(String key, ScanTrigger trigger, Instant startedAt, Instant finishedAt, ScanStatus status,
                      String reason, Result result) {

    /**
     * @param session    the trading day whose close was used
     * @param totalKzt   the wallet's total value the sizes were computed from
     * @param oneRKzt    1R of that wallet
     * @param usdKzt     the FX rate used
     * @param spyClose   SPY's close of that day, to compare the shortlist with the market later
     * @param listed     tradable symbols Alpaca lists
     * @param excluded   how many of them are not common stock, by kind
     * @param candidates every common stock with the stage it stopped at
     */
    public record Result(LocalDate session, BigDecimal totalKzt, BigDecimal oneRKzt, BigDecimal usdKzt,
                         BigDecimal spyClose, int listed, Map<ListingClass, Integer> excluded,
                         List<ScanCandidate> candidates) {

        /** How many symbols stopped at each stage; every stage is present. */
        public Map<ScanStage, Integer> counts() {
            Map<ScanStage, Integer> counts = new EnumMap<>(ScanStage.class);
            for (ScanStage stage : ScanStage.values()) {
                counts.put(stage, 0);
            }
            counts.put(ScanStage.LISTING, excluded.values().stream().mapToInt(Integer::intValue).sum());
            candidates.forEach(c -> counts.merge(c.stage(), 1, Integer::sum));
            return counts;
        }
    }

    /** The shortlist, largest turnover first; empty when the scan failed. */
    public List<ScanCandidate> shortlist() {
        return result == null ? List.of() : result.candidates().stream().filter(ScanCandidate::shortlisted).toList();
    }
}
