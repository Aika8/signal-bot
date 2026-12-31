package io.github.signalbot.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** The start of the comparison with SPY, and the sums the result needs (D-019). */
@Repository
public class ResultStore {

    public record Baseline(Instant startedAt, LocalDate session, BigDecimal equityKzt, BigDecimal spyClose,
                           BigDecimal usdKzt) {
    }

    /**
     * How the stocks of one group did against SPY since the scan that listed them.
     *
     * @param role         PROPOSED, REJECTED or CONTROL
     * @param counted      stocks with a price in the latest scan
     * @param missing      stocks without one
     * @param againstSpy   mean of (stock's change − SPY's change), percentage points; {@code null} when none counted
     */
    public record GroupScore(String role, int counted, int missing, BigDecimal againstSpy) {
    }

    private final JdbcClient db;

    public ResultStore(JdbcClient db) {
        this.db = db;
    }

    public Optional<Baseline> baseline() {
        return db.sql("SELECT started_at, session_date, equity_kzt, spy_close, usd_kzt FROM result_baseline")
                .query((rs, i) -> new Baseline(rs.getTimestamp("started_at").toInstant(),
                        rs.getObject("session_date", LocalDate.class), rs.getBigDecimal("equity_kzt"),
                        rs.getBigDecimal("spy_close"), rs.getBigDecimal("usd_kzt")))
                .optional();
    }

    /** Stores the start once; {@code false} when there is one already. */
    public boolean start(Baseline b) {
        return db.sql("INSERT INTO result_baseline (started_at, session_date, equity_kzt, spy_close, usd_kzt) "
                        + "VALUES (:at, :session, :equity, :spy, :rate) ON CONFLICT DO NOTHING")
                .param("at", Timestamp.from(b.startedAt())).param("session", b.session())
                .param("equity", b.equityKzt()).param("spy", b.spyClose()).param("rate", b.usdKzt())
                .update() == 1;
    }

    /** Whether anything was ever booked in the paper wallet. */
    public boolean anyTrade() {
        return db.sql("SELECT EXISTS (SELECT 1 FROM paper_trade)").query(Boolean.class).single();
    }

    public BigDecimal taxSince(Instant from) {
        return db.sql("SELECT COALESCE(SUM(tax_amount), 0) FROM tax_ledger WHERE accrued_at >= :from")
                .param("from", Timestamp.from(from)).query(BigDecimal.class).single();
    }

    /**
     * Each reviewed stock's price change from its scan to the latest finished scan, minus SPY's over the same time;
     * dividends are left out on both sides. A stock split in between would distort its line.
     */
    public List<GroupScore> groupScores() {
        return db.sql("""
                        WITH latest AS (
                            SELECT id, session_date, spy_close FROM scan_run WHERE status = 'DONE'
                            ORDER BY session_date DESC, id DESC LIMIT 1)
                        SELECT p.role,
                               COUNT(now.close) AS counted,
                               COUNT(*) - COUNT(now.close) AS missing,
                               ROUND(AVG((now.close / was.close - latest.spy_close / r.spy_close) * 100), 2) AS score
                        FROM scan_pick p
                        JOIN scan_run r ON r.id = p.run_id
                        JOIN scan_candidate was ON was.run_id = p.run_id AND was.symbol = p.symbol
                        CROSS JOIN latest
                        LEFT JOIN scan_candidate now ON now.run_id = latest.id AND now.symbol = p.symbol
                        WHERE r.session_date < latest.session_date
                        GROUP BY p.role
                        ORDER BY CASE p.role WHEN 'PROPOSED' THEN 1 WHEN 'REJECTED' THEN 2 ELSE 3 END
                        """)
                .query((rs, i) -> new GroupScore(rs.getString("role"), rs.getInt("counted"), rs.getInt("missing"),
                        rs.getBigDecimal("score")))
                .list();
    }
}
