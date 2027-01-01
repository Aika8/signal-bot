package io.github.signalbot.persistence;

import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;

/** Exits that fired and whose SELL is not submitted yet (D-013): one row per symbol, so a restart does not lose them. */
@Repository
public class FiredExitStore {

    private final JdbcClient db;

    public FiredExitStore(JdbcClient db) {
        this.db = db;
    }

    public void save(ExitSignal signal, Instant firedAt) {
        db.sql("""
                        INSERT INTO fired_exits (symbol, exit_type, trigger_price, level, suggested_limit, fired_at)
                        VALUES (:symbol, :type, :price, :level, :limit, :at)
                        ON CONFLICT (symbol) DO UPDATE SET exit_type = EXCLUDED.exit_type,
                            trigger_price = EXCLUDED.trigger_price, level = EXCLUDED.level,
                            suggested_limit = EXCLUDED.suggested_limit, fired_at = EXCLUDED.fired_at
                        """)
                .param("symbol", signal.symbol()).param("type", signal.type().name())
                .param("price", signal.triggerPrice()).param("level", signal.level(), Types.NUMERIC)
                .param("limit", signal.suggestedLimit(), Types.NUMERIC).param("at", Timestamp.from(firedAt))
                .update();
    }

    /** Whether an exit of the symbol fired and has no SELL yet. */
    public boolean waiting(String symbol) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM fired_exits WHERE symbol = :symbol)").param("symbol", symbol)
                .query(Boolean.class).single();
    }

    public void delete(String symbol) {
        db.sql("DELETE FROM fired_exits WHERE symbol = :symbol").param("symbol", symbol).update();
    }

    /**
     * What a restart interrupted, called before the guards are armed. A guard older than the exit is the one that
     * fired, so it is deleted; an exit whose SELL exists already (the stop came right after it was submitted) is
     * forgotten.
     *
     * @return the exits still to be submitted
     */
    @Transactional
    public List<ExitSignal> restore() {
        db.sql("DELETE FROM position_guards g USING fired_exits f WHERE g.sec_code = f.symbol "
                + "AND g.armed_at <= f.fired_at").update();
        db.sql("DELETE FROM fired_exits f WHERE EXISTS (SELECT 1 FROM executions e WHERE e.symbol = f.symbol "
                + "AND e.source = 'EXIT' AND e.pushed_at >= f.fired_at)").update();
        return db.sql("SELECT symbol, exit_type, trigger_price, level, suggested_limit FROM fired_exits ORDER BY symbol")
                .query((rs, i) -> new ExitSignal(rs.getString("symbol"), ExitType.valueOf(rs.getString("exit_type")),
                        rs.getBigDecimal("trigger_price"), rs.getBigDecimal("level"),
                        rs.getBigDecimal("suggested_limit")))
                .list();
    }
}
