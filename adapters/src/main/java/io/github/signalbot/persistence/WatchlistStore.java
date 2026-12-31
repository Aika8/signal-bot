package io.github.signalbot.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The approved watchlist (D-018): one row per stay of a symbol on the list, so the history is kept. */
@Repository
public class WatchlistStore {

    /** A symbol on the list now. */
    public record WatchedSymbol(String symbol, String company, String sector, Instant addedAt) {
    }

    private final JdbcClient db;

    public WatchlistStore(JdbcClient db) {
        this.db = db;
    }

    /** The symbols on the list now, in alphabetical order. */
    public List<WatchedSymbol> active() {
        return db.sql("SELECT symbol, company, sector, added_at FROM watchlist WHERE removed_at IS NULL "
                        + "ORDER BY symbol")
                .query((rs, i) -> new WatchedSymbol(rs.getString("symbol"), rs.getString("company"),
                        rs.getString("sector"), rs.getTimestamp("added_at").toInstant()))
                .list();
    }

    /** Puts {@code symbol} on the list; {@code false} when it is on it already. */
    public boolean add(String symbol, String company, String sector, Long scanRunId, Instant at) {
        return db.sql("INSERT INTO watchlist (symbol, company, sector, scan_run_id, added_at) "
                        + "VALUES (:symbol, :company, :sector, :run, :at) "
                        + "ON CONFLICT (symbol) WHERE removed_at IS NULL DO NOTHING")
                .param("symbol", symbol).param("company", company).param("sector", sector)
                .param("run", scanRunId, java.sql.Types.BIGINT).param("at", Timestamp.from(at))
                .update() == 1;
    }

    /** Takes {@code symbol} off the list; {@code false} when it is not on it. */
    public boolean remove(String symbol, Instant at) {
        return db.sql("UPDATE watchlist SET removed_at = :at WHERE symbol = :symbol AND removed_at IS NULL")
                .param("at", Timestamp.from(at)).param("symbol", symbol)
                .update() == 1;
    }

    public Optional<WatchedSymbol> find(String symbol) {
        return active().stream().filter(w -> w.symbol().equals(symbol)).findFirst();
    }
}
