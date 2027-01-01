package io.github.signalbot.scan;

import io.github.signalbot.application.scan.Sector;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What the model is told about one stock (D-018). No price change of any period is in it: the choice must not follow
 * recent growth.
 *
 * @param note        the scan's own word on a watched stock that is not on the shortlist; {@code null} otherwise
 * @param news        newest first; {@code null} = could not be read, empty = none
 * @param earnings    oldest first; {@code null} = could not be read, empty = none
 */
record Dossier(String symbol, String company, Sector sector, BigDecimal close, BigDecimal atrPct,
               BigDecimal turnoverUsd, String note, List<Headline> news, List<Earnings> earnings) {

    record Headline(Instant ts, String source, String text) {
    }

    /** One report; the numbers are {@code null} until it is out or when the source has none. */
    record Earnings(LocalDate date, BigDecimal epsActual, BigDecimal epsEstimate, BigDecimal revenueActual,
                    BigDecimal revenueEstimate) {
    }

    boolean incomplete() {
        return news == null || earnings == null;
    }
}
