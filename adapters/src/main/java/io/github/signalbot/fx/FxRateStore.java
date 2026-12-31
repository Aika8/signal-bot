package io.github.signalbot.fx;

import io.github.signalbot.domain.model.Ccy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

/** The rates read so far ({@code fx_rates}, V10): one row per currency, day and source. */
@Repository
public class FxRateStore {

    private final JdbcClient db;

    public FxRateStore(JdbcClient db) {
        this.db = db;
    }

    /** Both currencies or none; a second reading of the same day replaces the first (the bank corrected it). */
    @Transactional
    public void save(FxSnapshot rates, Instant fetchedAt) {
        save(Ccy.USD, rates, fetchedAt);
        save(Ccy.EUR, rates, fetchedAt);
    }

    private void save(Ccy currency, FxSnapshot rates, Instant fetchedAt) {
        db.sql("""
                        INSERT INTO fx_rates (currency, rate_date, rate, source, fetched_at)
                        VALUES (:currency, :date, :rate, :source, :fetchedAt)
                        ON CONFLICT (currency, rate_date, source) DO UPDATE SET
                            rate = EXCLUDED.rate, fetched_at = EXCLUDED.fetched_at
                        """)
                .param("currency", currency.name())
                .param("date", rates.date())
                .param("rate", rates.rateOf(currency))
                .param("source", rates.source())
                .param("fetchedAt", Timestamp.from(fetchedAt))
                .update();
    }

    /** The newest day not after {@code today} that has both currencies. */
    public Optional<FxSnapshot> newest(String source, LocalDate today) {
        return db.sql("""
                        SELECT usd.rate_date, usd.rate AS usd, eur.rate AS eur
                        FROM fx_rates usd
                        JOIN fx_rates eur ON eur.rate_date = usd.rate_date AND eur.source = usd.source
                                         AND eur.currency = 'EUR'
                        WHERE usd.currency = 'USD' AND usd.source = :source AND usd.rate_date <= :today
                        ORDER BY usd.rate_date DESC
                        LIMIT 1
                        """)
                .param("source", source)
                .param("today", today)
                .query((rs, i) -> new FxSnapshot(rs.getBigDecimal("usd"), rs.getBigDecimal("eur"),
                        rs.getObject("rate_date", LocalDate.class), source))
                .optional();
    }
}
