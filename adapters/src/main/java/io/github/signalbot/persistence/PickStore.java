package io.github.signalbot.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** What the review proposed, rejected and drew as the control group, and what the operator answered (D-018). */
@Repository
public class PickStore {

    public enum Role { PROPOSED, REJECTED, CONTROL }

    public enum State { PENDING, APPROVED, DECLINED, EXPIRED }

    /** A row to store; {@code risk} and {@code replaces} only for {@link Role#PROPOSED}. */
    public record NewPick(String symbol, Role role, String company, String sector, String reason, String risk,
                          String replaces) {
    }

    /** A proposed stock. */
    public record Proposal(long id, long runId, String symbol, String company, String sector, String reason,
                           String risk, String replaces, State state) {
    }

    private static final String PROPOSALS = "SELECT id, run_id, symbol, company, sector, reason, risk, replaces, state"
            + " FROM scan_pick WHERE role = 'PROPOSED' AND ";

    private final JdbcClient db;

    public PickStore(JdbcClient db) {
        this.db = db;
    }

    /** Stores one review; proposals of earlier ones that were never answered become {@link State#EXPIRED}. */
    @Transactional
    public List<Proposal> save(String runKey, List<NewPick> picks, Instant at) {
        long runId = db.sql("SELECT id FROM scan_run WHERE run_key = :key").param("key", runKey)
                .query(Long.class).single();
        db.sql("UPDATE scan_pick SET state = 'EXPIRED', decided_at = :at WHERE state = 'PENDING'")
                .param("at", Timestamp.from(at)).update();
        for (NewPick pick : picks) {
            db.sql("""
                            INSERT INTO scan_pick (run_id, symbol, role, company, sector, reason, risk, replaces, state,
                                created_at)
                            VALUES (:run, :symbol, :role, :company, :sector, :reason, :risk, :replaces, :state, :at)
                            """)
                    .param("run", runId).param("symbol", pick.symbol()).param("role", pick.role().name())
                    .param("company", pick.company()).param("sector", pick.sector())
                    .param("reason", pick.reason()).param("risk", pick.risk()).param("replaces", pick.replaces())
                    .param("state", pick.role() == Role.PROPOSED ? State.PENDING.name() : null)
                    .param("at", Timestamp.from(at)).update();
        }
        return db.sql(PROPOSALS + "run_id = :run ORDER BY id").param("run", runId).query(PickStore::map).list();
    }

    /** Proposals still waiting for an answer, in the order they were proposed. */
    public List<Proposal> pending() {
        return db.sql(PROPOSALS + "state = 'PENDING' ORDER BY id").query(PickStore::map).list();
    }

    public Optional<Proposal> find(long id) {
        return db.sql(PROPOSALS + "id = :id").param("id", id).query(PickStore::map).optional();
    }

    /** Answers a waiting proposal; {@code false} when it was not waiting any more. */
    public boolean decide(long id, State state, Instant at) {
        return db.sql("UPDATE scan_pick SET state = :state, decided_at = :at WHERE id = :id AND state = 'PENDING'")
                .param("state", state.name()).param("at", Timestamp.from(at)).param("id", id)
                .update() == 1;
    }

    private static Proposal map(ResultSet rs, int i) throws SQLException {
        return new Proposal(rs.getLong("id"), rs.getLong("run_id"), rs.getString("symbol"), rs.getString("company"),
                rs.getString("sector"), rs.getString("reason"), rs.getString("risk"), rs.getString("replaces"),
                State.valueOf(rs.getString("state")));
    }
}
