package io.github.signalbot.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;

/**
 * Persists every Claude attempt with its cost and the state of each budget (V9, D-014). SQL only: the rules are in
 * {@code ClaudeBudget}, which runs {@link #lock} and the methods after it in one transaction.
 */
@Repository
public class ClaudeCallStore {

    /** What an attempt costs as far as the budget is concerned: known, or the reserved worst case. */
    private static final String COUNTED_USD = """
            CASE status WHEN 'SETTLED' THEN actual_usd
                        WHEN 'RESERVED' THEN reserved_usd
                        WHEN 'UNKNOWN' THEN reserved_usd
                        ELSE 0 END""";

    /** The two limits of a budget, each with its own columns in {@code claude_budgets}. */
    public enum Limit {
        /** The whole cap. */
        CAP("cap_reached_usd", "cap_told_usd"),
        /** The cap minus the held reserve: what a symbol that is not held may use. */
        SHARED("shared_reached_usd", "shared_told_usd");

        private final String reachedColumn;
        private final String toldColumn;

        Limit(String reachedColumn, String toldColumn) {
            this.reachedColumn = reachedColumn;
            this.toldColumn = toldColumn;
        }
    }

    /** What identifies an attempt: names of the enums in {@code decision}, the model, the budget key. */
    public record Call(String bucket, String budgetKey, String purpose, String symbol, String model) {
    }

    /** @param total everything counted, {@code inFlight} the part of it still waiting for an answer */
    public record Spent(BigDecimal total, BigDecimal inFlight) {
    }

    public record Totals(int calls, BigDecimal usd) {
    }

    /** @param withoutEstimate the calls whose cost could not be estimated; {@code estimatedUsd} leaves them out */
    public record DryRunTotals(int calls, int capWouldStop, int withoutEstimate, BigDecimal estimatedUsd) {
    }

    private final JdbcClient db;

    public ClaudeCallStore(JdbcClient db) {
        this.db = db;
    }

    /** Creates the budget's row when missing and locks it until the transaction ends. */
    public void lock(String bucket, String budgetKey) {
        db.sql("INSERT INTO claude_budgets (bucket, budget_key) VALUES (:bucket, :key) ON CONFLICT DO NOTHING")
                .param("bucket", bucket).param("key", budgetKey).update();
        db.sql("SELECT 1 FROM claude_budgets WHERE bucket = :bucket AND budget_key = :key FOR UPDATE")
                .param("bucket", bucket).param("key", budgetKey).query(Integer.class).single();
    }

    /** Whether the limit was already reached at {@code usd} or more: a limit raised since then is open again. */
    public boolean isReached(String bucket, String budgetKey, Limit limit, BigDecimal usd) {
        return atLeast(limit.reachedColumn, bucket, budgetKey, usd);
    }

    public void markReached(String bucket, String budgetKey, Limit limit, BigDecimal usd) {
        set(limit.reachedColumn, bucket, budgetKey, usd);
    }

    /** Whether the operator was told that the limit was reached at {@code usd} or more. */
    public boolean isTold(String bucket, String budgetKey, Limit limit, BigDecimal usd) {
        return atLeast(limit.toldColumn, bucket, budgetKey, usd);
    }

    public void markTold(String bucket, String budgetKey, Limit limit, BigDecimal usd) {
        set(limit.toldColumn, bucket, budgetKey, usd);
    }

    /** @param inFlightSince a RESERVED row created after this moment may still get its answer */
    public Spent spent(String bucket, String budgetKey, Instant inFlightSince) {
        return db.sql("SELECT COALESCE(SUM(" + COUNTED_USD + """
                        ), 0) AS total,
                               COALESCE(SUM(reserved_usd) FILTER
                                   (WHERE status = 'RESERVED' AND created_at > :since), 0) AS in_flight
                        FROM claude_calls WHERE bucket = :bucket AND budget_key = :key
                        """)
                .param("since", Timestamp.from(inFlightSince)).param("bucket", bucket).param("key", budgetKey)
                .query((rs, i) -> new Spent(rs.getBigDecimal("total"), rs.getBigDecimal("in_flight")))
                .single();
    }

    /** The estimated cost of the dry-run calls the cap would have let through. */
    public BigDecimal dryRunSpent(String bucket, String budgetKey) {
        return db.sql("""
                        SELECT COALESCE(SUM(estimated_usd), 0) FROM claude_calls
                        WHERE bucket = :bucket AND budget_key = :key AND status = 'DRY_RUN' AND NOT cap_would_stop
                        """)
                .param("bucket", bucket).param("key", budgetKey).query(BigDecimal.class).single();
    }

    public long insertReserved(Call call, BigDecimal reservedUsd, Instant at) {
        return db.sql("""
                        INSERT INTO claude_calls (bucket, budget_key, purpose, symbol, model, status, reserved_usd,
                                                  created_at)
                        VALUES (:bucket, :key, :purpose, :symbol, :model, 'RESERVED', :reserved, :at)
                        RETURNING id
                        """)
                .param("bucket", call.bucket()).param("key", call.budgetKey()).param("purpose", call.purpose())
                .param("symbol", call.symbol(), Types.VARCHAR).param("model", call.model())
                .param("reserved", reservedUsd).param("at", Timestamp.from(at))
                .query(Long.class).single();
    }

    public void insertDryRun(Call call, Long inputTokens, Long outputTokens, BigDecimal estimatedUsd,
                             boolean capWouldStop, Instant at) {
        db.sql("""
                        INSERT INTO claude_calls (bucket, budget_key, purpose, symbol, model, status, estimated_usd,
                                                  cap_would_stop, input_tokens, output_tokens, created_at)
                        VALUES (:bucket, :key, :purpose, :symbol, :model, 'DRY_RUN', :estimated, :stop, :input,
                                :output, :at)
                        """)
                .param("bucket", call.bucket()).param("key", call.budgetKey()).param("purpose", call.purpose())
                .param("symbol", call.symbol(), Types.VARCHAR).param("model", call.model())
                .param("estimated", estimatedUsd, Types.NUMERIC).param("stop", capWouldStop)
                .param("input", inputTokens, Types.BIGINT).param("output", outputTokens, Types.BIGINT)
                .param("at", Timestamp.from(at))
                .update();
    }

    public void settle(long id, BigDecimal actualUsd, long input, long output, long cacheWrite, long cacheRead,
                       Instant at) {
        db.sql("""
                        UPDATE claude_calls SET status = 'SETTLED', actual_usd = :actual, input_tokens = :input,
                            output_tokens = :output, cache_write_tokens = :cacheWrite,
                            cache_read_tokens = :cacheRead, finished_at = :at
                        WHERE id = :id AND status = 'RESERVED'
                        """)
                .param("actual", actualUsd).param("input", input).param("output", output)
                .param("cacheWrite", cacheWrite).param("cacheRead", cacheRead)
                .param("at", Timestamp.from(at)).param("id", id)
                .update();
    }

    /** Not billed: the reservation no longer counts. */
    public void release(long id, Instant at) {
        finish(id, "RELEASED", at);
    }

    /** Nobody knows whether it was billed: the reservation keeps counting. */
    public void markUnknown(long id, Instant at) {
        finish(id, "UNKNOWN", at);
    }

    /** Attempts of a bucket in {@code [from, to)} that cost or may have cost money, with their counted cost. */
    public Totals totalsBetween(String bucket, Instant from, Instant to) {
        return db.sql("SELECT COUNT(*) AS calls, COALESCE(SUM(" + COUNTED_USD + """
                        ), 0) AS usd
                        FROM claude_calls
                        WHERE bucket = :bucket AND status IN ('SETTLED', 'RESERVED', 'UNKNOWN')
                          AND created_at >= :from AND created_at < :to
                        """)
                .param("bucket", bucket).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query((rs, i) -> new Totals(rs.getInt("calls"), rs.getBigDecimal("usd")))
                .single();
    }

    public DryRunTotals dryRunBetween(String bucket, Instant from, Instant to) {
        return db.sql("""
                        SELECT COUNT(*) AS calls,
                               COUNT(*) FILTER (WHERE cap_would_stop) AS would_stop,
                               COUNT(*) FILTER (WHERE estimated_usd IS NULL) AS without_estimate,
                               COALESCE(SUM(estimated_usd), 0) AS usd
                        FROM claude_calls
                        WHERE bucket = :bucket AND status = 'DRY_RUN' AND created_at >= :from AND created_at < :to
                        """)
                .param("bucket", bucket).param("from", Timestamp.from(from)).param("to", Timestamp.from(to))
                .query((rs, i) -> new DryRunTotals(rs.getInt("calls"), rs.getInt("would_stop"),
                        rs.getInt("without_estimate"), rs.getBigDecimal("usd")))
                .single();
    }

    private void finish(long id, String status, Instant at) {
        db.sql("UPDATE claude_calls SET status = :status, finished_at = :at WHERE id = :id AND status = 'RESERVED'")
                .param("status", status).param("at", Timestamp.from(at)).param("id", id).update();
    }

    private boolean atLeast(String column, String bucket, String budgetKey, BigDecimal usd) {
        return db.sql("SELECT COUNT(*) FROM claude_budgets WHERE bucket = :bucket AND budget_key = :key AND "
                        + column + " >= :usd")
                .param("bucket", bucket).param("key", budgetKey).param("usd", usd)
                .query(Integer.class).single() > 0;
    }

    private void set(String column, String bucket, String budgetKey, BigDecimal usd) {
        db.sql("UPDATE claude_budgets SET " + column + " = :usd WHERE bucket = :bucket AND budget_key = :key")
                .param("usd", usd).param("bucket", bucket).param("key", budgetKey).update();
    }
}
