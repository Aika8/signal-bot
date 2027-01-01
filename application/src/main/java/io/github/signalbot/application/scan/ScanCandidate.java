package io.github.signalbot.application.scan;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * One symbol of a scan with everything measured before it stopped; what was not reached is {@code null}.
 *
 * @param symbol          the ticker
 * @param company         the company's name; the security name until the profile is known
 * @param financialStatus Nasdaq's status letter, empty when none
 * @param sector          the sector, once known
 * @param close           last completed close, USD
 * @param turnoverUsd     mean of close × volume over the turnover window, USD, scale 2
 * @param atr             ATR(14), USD
 * @param atrPct          ATR(14) as a percent of the close, scale 2
 * @param oneShareRiskKzt what one share loses at the 2 × ATR stop including its round-trip fees, KZT
 * @param quantity        whole shares the live sizing would buy at that stop
 * @param stage           where the symbol stopped
 * @param reason          why, for the operator and the log
 */
public record ScanCandidate(String symbol, String company, String financialStatus, Sector sector, BigDecimal close,
                            BigDecimal turnoverUsd, BigDecimal atr, BigDecimal atrPct, BigDecimal oneShareRiskKzt,
                            Long quantity, ScanStage stage, String reason) {

    public ScanCandidate {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(company, "company");
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(reason, "reason");
    }

    public boolean shortlisted() {
        return stage == ScanStage.SHORTLISTED;
    }

    ScanCandidate stoppedAt(ScanStage newStage, String newReason) {
        return new ScanCandidate(symbol, company, financialStatus, sector, close, turnoverUsd, atr, atrPct,
                oneShareRiskKzt, quantity, newStage, newReason);
    }

    ScanCandidate withCompany(String newCompany, Sector newSector) {
        return new ScanCandidate(symbol, newCompany, financialStatus, newSector, close, turnoverUsd, atr, atrPct,
                oneShareRiskKzt, quantity, stage, reason);
    }
}
