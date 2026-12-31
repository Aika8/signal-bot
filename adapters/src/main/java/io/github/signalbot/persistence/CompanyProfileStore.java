package io.github.signalbot.persistence;

import io.github.signalbot.application.scan.CompanyProfile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The {@code company_profile} cache of the market scan (D-017). */
@Repository
public class CompanyProfileStore {

    private final JdbcClient db;

    public CompanyProfileStore(JdbcClient db) {
        this.db = db;
    }

    /** Every profile fetched after {@code instant}, by symbol. */
    public Map<String, CompanyProfile> fetchedAfter(Instant instant) {
        return db.sql("SELECT symbol, name, industry, country FROM company_profile WHERE fetched_at > :after")
                .param("after", Timestamp.from(instant))
                .query((rs, i) -> new CompanyProfile(rs.getString("symbol"), rs.getString("name"),
                        rs.getString("industry"), rs.getString("country")))
                .list().stream()
                .collect(Collectors.toMap(CompanyProfile::symbol, Function.identity()));
    }

    /** Stores a fresh profile over an older one. */
    public void save(CompanyProfile profile, Instant fetchedAt) {
        db.sql("""
                        INSERT INTO company_profile (symbol, name, industry, country, fetched_at)
                        VALUES (:symbol, :name, :industry, :country, :fetchedAt)
                        ON CONFLICT (symbol) DO UPDATE SET name = EXCLUDED.name, industry = EXCLUDED.industry,
                            country = EXCLUDED.country, fetched_at = EXCLUDED.fetched_at
                        """)
                .param("symbol", profile.symbol())
                .param("name", profile.name())
                .param("industry", profile.industry())
                .param("country", profile.country())
                .param("fetchedAt", Timestamp.from(fetchedAt))
                .update();
    }
}
