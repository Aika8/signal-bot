package io.github.signalbot.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.application.scan.ScanLimits;
import io.github.signalbot.application.scan.ScanStage;
import io.github.signalbot.scan.ScanRun;
import io.github.signalbot.scan.ScanStatus;
import io.github.signalbot.scan.ScanTrigger;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The log of the market scan (D-017): {@code scan_run} and {@code scan_candidate}. Stored one by one are the stocks
 * without usable bars and all that got past price and turnover; the rest (thousands of small ones) are only counted.
 */
@Repository
public class ScanStore {

    /** Stages whose stocks are counted, not stored. */
    static final Set<ScanStage> COUNTED_ONLY = EnumSet.of(ScanStage.LISTING, ScanStage.PRICE, ScanStage.TURNOVER);

    private final JdbcClient db;
    private final ObjectMapper json = new ObjectMapper();

    public ScanStore(JdbcClient db) {
        this.db = db;
    }

    /**
     * Records the start. The caller lets one scan run at a time and the worker is one process, so a row still
     * {@code RUNNING} belongs to a process that died: it is closed as failed.
     */
    @Transactional
    public void start(String key, ScanTrigger trigger, Instant startedAt, ScanLimits limits, BigDecimal riskPct) {
        db.sql("UPDATE scan_run SET status = 'FAILED', reason = 'interrupted: the service stopped', finished_at = :now"
                        + " WHERE status = 'RUNNING'")
                .param("now", Timestamp.from(startedAt))
                .update();
        Map<String, Object> thresholds = new LinkedHashMap<>();
        thresholds.put("minTurnoverUsd", limits.minTurnoverUsd());
        thresholds.put("minPriceUsd", limits.minPriceUsd());
        thresholds.put("minAtrPct", limits.minAtrPct());
        thresholds.put("maxAtrPct", limits.maxAtrPct());
        thresholds.put("perSector", limits.perSector());
        thresholds.put("riskPerTradePct", riskPct);
        db.sql("""
                        INSERT INTO scan_run (run_key, started_by, status, started_at, thresholds)
                        VALUES (:key, :trigger, :status, :startedAt, CAST(:thresholds AS jsonb))
                        """)
                .param("key", key)
                .param("trigger", trigger.name())
                .param("status", ScanStatus.RUNNING.name())
                .param("startedAt", Timestamp.from(startedAt))
                .param("thresholds", toJson(thresholds))
                .update();
    }

    /** Records the end and, for a finished scan, its candidates; all or nothing. */
    @Transactional
    public void finish(ScanRun run) {
        ScanRun.Result result = run.result();
        long id = db.sql("""
                        UPDATE scan_run SET status = :status, reason = :reason, finished_at = :finishedAt,
                            session_date = :session, total_kzt = :total, usd_kzt = :usdKzt, spy_close = :spy,
                            counts = CAST(:counts AS jsonb)
                        WHERE run_key = :key RETURNING id
                        """)
                .param("status", run.status().name())
                .param("reason", run.reason())
                .param("finishedAt", Timestamp.from(run.finishedAt()))
                .param("session", result == null ? null : result.session())
                .param("total", result == null ? null : result.totalKzt())
                .param("usdKzt", result == null ? null : result.usdKzt())
                .param("spy", result == null ? null : result.spyClose())
                .param("counts", result == null ? null : toJson(counts(result)))
                .param("key", run.key())
                .query(Long.class).single();
        if (result == null) {
            return;
        }
        for (ScanCandidate c : result.candidates()) {
            if (!COUNTED_ONLY.contains(c.stage())) {
                insert(id, c, result.oneRKzt());
            }
        }
    }

    private void insert(long runId, ScanCandidate c, BigDecimal oneR) {
        db.sql("""
                        INSERT INTO scan_candidate (run_id, symbol, company, financial_status, sector, close,
                            turnover_usd, atr, atr_pct, one_share_risk_kzt, one_r_kzt, quantity, stage, reason,
                            shortlisted)
                        VALUES (:run, :symbol, :company, :financialStatus, :sector, :close, :turnover, :atr, :atrPct,
                            :risk, :oneR, :quantity, :stage, :reason, :shortlisted)
                        """)
                .param("run", runId)
                .param("symbol", c.symbol())
                .param("company", c.company())
                .param("financialStatus", c.financialStatus())
                .param("sector", c.sector() == null ? null : c.sector().name())
                .param("close", c.close())
                .param("turnover", c.turnoverUsd())
                .param("atr", c.atr())
                .param("atrPct", c.atrPct())
                .param("risk", c.oneShareRiskKzt())
                .param("oneR", oneR)
                .param("quantity", c.quantity())
                .param("stage", c.stage().name())
                .param("reason", c.reason())
                .param("shortlisted", c.shortlisted())
                .update();
    }

    private static Map<String, Object> counts(ScanRun.Result result) {
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("LISTED", result.listed());
        result.counts().forEach((stage, n) -> counts.put(stage.name(), n));
        Map<String, Integer> excluded = new LinkedHashMap<>();
        result.excluded().forEach((kind, n) -> excluded.put(kind.name(), n));
        counts.put("EXCLUDED", excluded);
        return counts;
    }

    private String toJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot write scan JSON", e);
        }
    }
}
