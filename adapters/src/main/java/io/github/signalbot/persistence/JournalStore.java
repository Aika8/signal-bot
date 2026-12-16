package io.github.signalbot.persistence;

import io.github.signalbot.application.review.ClosedPositions;
import io.github.signalbot.application.review.JournalEntry;
import io.github.signalbot.decision.ClaudeVerdictParser;
import io.github.signalbot.domain.model.Action;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read-only journal query (SB-602): the filled executions, their paper trades and the decisions behind them, as
 * {@link JournalEntry} rows. Changes nothing.
 *
 * <ul>
 *   <li>A trade is a position as in {@link ClosedPositions}: the filled executions of one symbol from the BUY that
 *       opens it while nothing is held until the held quantity returns to 0. Further BUYs add to it.</li>
 *   <li>Entry data comes from the opening BUY execution: fill date (Asia/Almaty), fill price, stop and stop source
 *       (lower case). Its reason is the rationale of the latest BUY decision of the symbol created at or before the
 *       execution's {@code pushed_at}, read from the stored response text with {@link ClaudeVerdictParser}; null
 *       when there is no such decision or the rationale is blank.</li>
 *   <li>The SELL that closes the position gives the exit date, exit price and exit kind: {@code verdict} for source
 *       VERDICT, {@code trail} for source EXIT with a {@code limit_price} (only trailing exits store one, SB-014),
 *       {@code stop} for source EXIT without. The result in R is the position's, computed by
 *       {@link ClosedPositions} from its SELLs' {@code paper_trade.result_r}; null when one of them has none.</li>
 * </ul>
 */
@Repository
public class JournalStore {

    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    private final JdbcClient db;
    private final ClaudeVerdictParser parser;

    public JournalStore(JdbcClient db, ClaudeVerdictParser parser) {
        this.db = db;
        this.parser = parser;
    }

    /** Every trade so far, open and closed, oldest opening fill first. */
    public List<JournalEntry> entries() {
        List<Fill> fills = db.sql("""
                        SELECT e.id, e.symbol, e.action, e.source, e.stop, e.stop_source, e.limit_price,
                               e.fill_price, COALESCE(t.quantity, e.fill_quantity, e.quantity) AS qty,
                               COALESCE(t.filled_at, e.resolved_at, e.pushed_at) AS filled_at, t.result_r,
                               d.symbol AS decision_symbol, d.created_at AS decision_at,
                               d.response->>'text' AS decision_text
                        FROM executions e
                        LEFT JOIN paper_trade t ON t.execution_id = e.id
                        LEFT JOIN LATERAL (
                            SELECT symbol, created_at, response FROM decisions
                            WHERE e.action = 'BUY' AND decisions.symbol = e.symbol AND decisions.action = 'BUY'
                              AND decisions.created_at <= e.pushed_at
                            ORDER BY decisions.created_at DESC, decisions.id DESC
                            LIMIT 1
                        ) d ON true
                        WHERE e.state = 'FILLED' AND e.action IN ('BUY', 'SELL')
                        ORDER BY COALESCE(t.filled_at, e.resolved_at, e.pushed_at), e.id
                        """)
                .query(this::fill)
                .list();
        return walk(fills);
    }

    private List<JournalEntry> walk(List<Fill> fills) {
        List<JournalEntry> entries = new ArrayList<>();
        Map<String, Position> open = new HashMap<>();
        for (Fill f : fills) {
            Position position = open.get(f.symbol);
            if (f.action == Action.BUY) {
                if (position == null) {
                    position = new Position(f, entries.size());
                    open.put(f.symbol, position);
                    entries.add(openEntry(f));
                }
                position.held = position.held.add(f.quantity);
                position.fills.add(new ClosedPositions.Fill(f.symbol, Action.BUY, f.quantity, null));
                continue;
            }
            if (position == null) {
                continue; // a SELL with nothing tracked as held has no entry to close
            }
            position.held = position.held.subtract(f.quantity);
            position.fills.add(new ClosedPositions.Fill(f.symbol, Action.SELL, f.quantity, f.resultR));
            if (position.held.signum() <= 0) {
                ClosedPositions closed = ClosedPositions.of(position.fills);
                BigDecimal r = closed.results().isEmpty() ? null : closed.results().get(0);
                Fill o = position.opening;
                entries.set(position.index, new JournalEntry(o.date(), o.symbol, o.price, o.stop, o.stopSource,
                        o.reason, f.date(), f.price, exitKind(f), r));
                open.remove(f.symbol);
            }
        }
        return entries;
    }

    private static JournalEntry openEntry(Fill f) {
        return new JournalEntry(f.date(), f.symbol, f.price, f.stop, f.stopSource, f.reason, null, null, null, null);
    }

    private static String exitKind(Fill sell) {
        if ("VERDICT".equals(sell.source)) {
            return "verdict";
        }
        if ("EXIT".equals(sell.source)) {
            return sell.limitPrice == null ? "stop" : "trail";
        }
        return null;
    }

    private Fill fill(ResultSet rs, int i) throws SQLException {
        String stopSource = rs.getString("stop_source");
        return new Fill(rs.getString("symbol"), Action.valueOf(rs.getString("action")), rs.getString("source"),
                rs.getBigDecimal("stop"), stopSource == null ? null : stopSource.toLowerCase(Locale.ROOT),
                rs.getBigDecimal("limit_price"), rs.getBigDecimal("fill_price"), rs.getBigDecimal("qty"),
                rs.getTimestamp("filled_at").toInstant(), rs.getBigDecimal("result_r"), reason(rs));
    }

    private String reason(ResultSet rs) throws SQLException {
        String text = rs.getString("decision_text");
        if (text == null) {
            return null;
        }
        String rationale = parser.parse(text, rs.getString("decision_symbol"),
                rs.getTimestamp("decision_at").toInstant()).verdict().rationale();
        return rationale == null || rationale.isBlank() ? null : rationale;
    }

    private record Fill(String symbol, Action action, String source, BigDecimal stop, String stopSource,
                        BigDecimal limitPrice, BigDecimal price, BigDecimal quantity, Instant filledAt,
                        BigDecimal resultR, String reason) {

        LocalDate date() {
            return filledAt.atZone(ALMATY).toLocalDate();
        }
    }

    private static final class Position {
        private final Fill opening;
        private final int index;
        private final List<ClosedPositions.Fill> fills = new ArrayList<>();
        private BigDecimal held = BigDecimal.ZERO;

        private Position(Fill opening, int index) {
            this.opening = opening;
            this.index = index;
        }
    }
}
