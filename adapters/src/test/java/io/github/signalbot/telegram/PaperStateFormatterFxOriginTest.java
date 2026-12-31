package io.github.signalbot.telegram;

import io.github.signalbot.application.account.AccountSnapshot;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.FxOrigin;
import io.github.signalbot.domain.model.Portfolio;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@code /portfolio} names the source and the day of an official rate (D-016). */
class PaperStateFormatterFxOriginTest {

    private static String fxLine(FxOrigin origin) {
        Portfolio portfolio = new Portfolio(List.of(), new BigDecimal("300000"),
                Map.of(Ccy.USD, new BigDecimal("456.730000")), Instant.parse("2026-12-28T13:00:00Z"), origin);
        return new PaperStateFormatter().format(new AccountSnapshot(portfolio, List.of())).lines().toList().get(2);
    }

    @Test
    void anOfficialRateShowsItsSourceAndDay() {
        assertEquals("FX (NBK 2026-12-28): 1 USD = 456.73 KZT",
                fxLine(new FxOrigin("NBK", LocalDate.of(2026, 12, 28))));
    }

    @Test
    void aConfiguredRateReadsAsBefore() {
        assertEquals("FX (configured): 1 USD = 456.73 KZT", fxLine(null));
    }
}
