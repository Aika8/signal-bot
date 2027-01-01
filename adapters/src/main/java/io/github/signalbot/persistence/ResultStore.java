package io.github.signalbot.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

/** The start of the comparison with SPY, and the sums the result needs (D-019). */
@Repository
public class ResultStore {

    public record Baseline(Instant startedAt, LocalDate session, BigDecimal equityKzt, BigDecimal spyClose,
                           BigDecimal usdKzt) {
    }

    /**
     * How the stocks a review proposed, those it rejected and the random ones did against SPY since their scan, in
     * percentage points.
     *
     * @param scans   scans counted, each with the same weight
     * @param leftOut scans not counted, because a group has no stock with a price in the latest one
     * @param missing stocks of all these scans without a price in the latest one
     */
    public record GroupScores(int scans, int leftOut, int missing, BigDecimal proposed, BigDecimal rejected, BigDecimal random) {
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

    /** Removes the start; only for a wallet that has never traded. */
    public void clear() {
        db.sql("DELETE FROM result_baseline").update();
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
     * Each group's mean price change from its scan to the latest finished one, minus SPY's over the same time. The
     * groups are compared inside one scan and then averaged over the scans: a stock that is rejected every week must
     * not count every week, and a proposal from long ago must not meet a rejection of last week. Only scans with a
     * price in all three groups count, the last one of a session. Dividends are left out on both sides; a stock split
     * in between would distort its line. Empty when no scan counts yet.
     */
    public Optional<GroupScores> groupScores() {
        return db.sql("""
                        WITH latest AS (
                            SELECT id, session_date, spy_close FROM scan_run WHERE status = 'DONE'
                            ORDER BY session_date DESC, id DESC LIMIT 1),
                        reviewed AS (
                            SELECT DISTINCT ON (r.session_date) r.id, r.spy_close FROM scan_run r CROSS JOIN latest
                            WHERE r.status = 'DONE' AND r.session_date < latest.session_date
                              AND EXISTS (SELECT 1 FROM scan_pick p WHERE p.run_id = r.id AND p.role = 'PROPOSED')
                            ORDER BY r.session_date, r.id DESC),
                        change AS (
                            SELECT p.run_id, p.role,
                                   (now.close / was.close - latest.spy_close / r.spy_close) * 100 AS points
                            FROM scan_pick p
                            JOIN reviewed r ON r.id = p.run_id
                            JOIN scan_candidate was ON was.run_id = p.run_id AND was.symbol = p.symbol
                            CROSS JOIN latest
                            LEFT JOIN scan_candidate now ON now.run_id = latest.id AND now.symbol = p.symbol),
                        per_scan AS (
                            SELECT COUNT(*) FILTER (WHERE points IS NULL AND role <> 'CONTROL') AS missing,
                                   AVG(points) FILTER (WHERE role = 'PROPOSED') AS proposed,
                                   AVG(points) FILTER (WHERE role = 'REJECTED') AS rejected,
                                   AVG(points) FILTER (WHERE role = 'CONTROL') AS random
                            FROM change GROUP BY run_id)
                        SELECT COUNT(*) FILTER (WHERE complete) AS scans,
                               COUNT(*) FILTER (WHERE NOT complete) AS left_out,
                               COALESCE(SUM(missing), 0) AS missing,
                               ROUND(AVG(proposed) FILTER (WHERE complete), 2) AS proposed,
                               ROUND(AVG(rejected) FILTER (WHERE complete), 2) AS rejected,
                               ROUND(AVG(random) FILTER (WHERE complete), 2) AS random
                        FROM (SELECT *, proposed IS NOT NULL AND rejected IS NOT NULL AND random IS NOT NULL
                                     AS complete FROM per_scan) s
                        """)
                .query((rs, i) -> new GroupScores(rs.getInt("scans"), rs.getInt("left_out"),
                        rs.getInt("missing"),
                        rs.getBigDecimal("proposed"), rs.getBigDecimal("rejected"), rs.getBigDecimal("random")))
                .optional().filter(g -> g.scans() > 0);
    }
}
