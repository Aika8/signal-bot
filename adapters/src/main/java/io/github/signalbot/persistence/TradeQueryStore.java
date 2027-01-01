package io.github.signalbot.persistence;

import io.github.signalbot.application.review.ClosedPositions;
import io.github.signalbot.application.review.WeeklyR;
import io.github.signalbot.domain.model.Action;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Read-side queries over the paper trade log. */
@Repository
public class TradeQueryStore {

    /**
     * A BUY trade of the position that is open now, with its execution's 1R and total fee (null when the trade
     * was booked outside the execution flow, or the execution has no such value).
     */
    public record OpeningBuy(BigDecimal quantity, BigDecimal riskKzt, BigDecimal feeTotalKzt, BigDecimal fxRate) {

        /** A BUY whose rate is not known. */
        public OpeningBuy(BigDecimal quantity, BigDecimal riskKzt, BigDecimal feeTotalKzt) {
            this(quantity, riskKzt, feeTotalKzt, null);
        }

        /** The same BUY with its KZT amounts at {@code rate}; unchanged when its own rate is not known or the same. */
        OpeningBuy at(BigDecimal rate) {
            if (fxRate == null || riskKzt == null || feeTotalKzt == null || fxRate.compareTo(rate) == 0) {
                return this;
            }
            return new OpeningBuy(quantity, riskKzt.multiply(rate).divide(fxRate, 4, RoundingMode.HALF_UP),
                    feeTotalKzt.multiply(rate).divide(fxRate, 4, RoundingMode.HALF_UP), rate);
        }
    }

    private final JdbcClient db;

    public TradeQueryStore(JdbcClient db) {
        this.db = db;
    }

    public long totalCount() {
        Long count = db.sql("SELECT COUNT(*) FROM paper_trade").query(Long.class).single();
        return count == null ? 0L : count;
    }

    public int countBetween(Instant from, Instant to) {
        Integer count = db.sql("SELECT COUNT(*) FROM paper_trade WHERE filled_at >= :from AND filled_at < :to")
                .param("from", java.sql.Timestamp.from(from))
                .param("to", java.sql.Timestamp.from(to))
                .query(Integer.class)
                .single();
        return count == null ? 0 : count;
    }

    public List<String> summariesBetween(Instant from, Instant to) {
        return db.sql("""
                        SELECT sec_code, action, quantity, fill_price, realized_gain
                        FROM paper_trade WHERE filled_at >= :from AND filled_at < :to
                        ORDER BY filled_at
                        """)
                .param("from", java.sql.Timestamp.from(from))
                .param("to", java.sql.Timestamp.from(to))
                .query((rs, i) -> String.format("%s %s x%s @ %s (realized %s KZT)",
                        rs.getString("action"), rs.getString("sec_code"),
                        rs.getBigDecimal("quantity").stripTrailingZeros().toPlainString(),
                        rs.getBigDecimal("fill_price").stripTrailingZeros().toPlainString(),
                        rs.getBigDecimal("realized_gain").stripTrailingZeros().toPlainString()))
                .list();
    }

    /**
     * The BUY trades of {@code symbol} filled at or after {@code openedAt} (the open position's opening time),
     * with {@code executions.risk_kzt} (SB-008) and {@code executions.fee_total} (V5) of their executions.
     */
    public List<OpeningBuy> openingBuys(String symbol, Instant openedAt) {
        return db.sql("""
                        SELECT t.quantity, e.risk_kzt, e.fee_total, t.fx_rate
                        FROM paper_trade t LEFT JOIN executions e ON e.id = t.execution_id
                        WHERE t.sec_code = :symbol AND t.action = 'BUY' AND t.filled_at >= :openedAt
                        ORDER BY t.filled_at
                        """)
                .param("symbol", symbol)
                .param("openedAt", java.sql.Timestamp.from(openedAt))
                .query((rs, i) -> new OpeningBuy(rs.getBigDecimal("quantity"), rs.getBigDecimal("risk_kzt"),
                        rs.getBigDecimal("fee_total"), rs.getBigDecimal("fx_rate")))
                .list();
    }

    /** Sets {@code paper_trade.result_r} on the trade of {@code executionId}; returns the number of rows updated. */
    public int setResultR(long executionId, BigDecimal resultR) {
        return db.sql("UPDATE paper_trade SET result_r = :r WHERE execution_id = :executionId")
                .param("r", resultR).param("executionId", executionId)
                .update();
    }

    /**
     * Results in R of every closed position so far, in closing order. A position (the fills of one symbol from the
     * first BUY until the held quantity returns to 0) is one trade; its R is the sum of its SELLs'
     * {@code paper_trade.result_r} (SB-015), see {@link ClosedPositions} (AUTO-20261206-10). A position with a SELL
     * without a result in R is left out here and counted by {@link #closedWithoutRCount()}; open positions count in
     * neither. Input for the nightly review's expectancy (SB-016).
     */
    public List<BigDecimal> closedResultsR() {
        return closedPositions().results();
    }

    /**
     * Number of closed positions so far with at least one SELL without a result in R (no usable 1R), so left out of
     * the expectancy; see {@link ClosedPositions}.
     */
    public long closedWithoutRCount() {
        return closedPositions().withoutR();
    }

    /**
     * Every closed position so far that has a result in R, with the time it closed (the {@code filled_at} of the
     * SELL that brought the held quantity back to 0), in closing order. Same positions and same R as
     * {@link #closedResultsR()}; input for the weekly review (SB-605).
     */
    public List<WeeklyR.ClosedTrade> closedTradesR() {
        List<Instant> filledAt = new ArrayList<>();
        List<ClosedPositions.Fill> fills = db.sql("""
                        SELECT sec_code, action, quantity, result_r, filled_at FROM paper_trade
                        ORDER BY filled_at, id
                        """)
                .query((rs, i) -> {
                    filledAt.add(rs.getTimestamp("filled_at").toInstant());
                    return new ClosedPositions.Fill(rs.getString("sec_code"),
                            Action.valueOf(rs.getString("action")), rs.getBigDecimal("quantity"),
                            rs.getBigDecimal("result_r"));
                })
                .list();
        return closedTrades(fills, filledAt);
    }

    /**
     * Pairs each result of {@link ClosedPositions} with the fill time of the SELL that closed it. The grouping rule
     * stays in {@link ClosedPositions} alone: the log is replayed one SELL at a time, and a SELL after which one more
     * result exists is the closing one.
     *
     * @param fills    paper trades, oldest first (see {@link ClosedPositions#of})
     * @param filledAt fill time of each element of {@code fills}, same size and order
     * @throws IllegalArgumentException if the two lists differ in size, or a fill is invalid for {@link ClosedPositions}
     */
    public static List<WeeklyR.ClosedTrade> closedTrades(List<ClosedPositions.Fill> fills, List<Instant> filledAt) {
        if (fills == null || filledAt == null || fills.size() != filledAt.size()) {
            throw new IllegalArgumentException("fills and filledAt must be non-null and of the same size");
        }
        ClosedPositions.of(fills); // validates every fill once, with ClosedPositions' own messages
        List<WeeklyR.ClosedTrade> trades = new ArrayList<>();
        int known = 0;
        for (int i = 0; i < fills.size(); i++) {
            ClosedPositions.Fill f = fills.get(i);
            if (f.action() != Action.SELL) {
                continue;
            }
            List<BigDecimal> results = ClosedPositions.of(fills.subList(0, i + 1)).results();
            if (results.size() > known) {
                known = results.size();
                trades.add(new WeeklyR.ClosedTrade(filledAt.get(i), results.get(known - 1)));
            }
        }
        return List.copyOf(trades);
    }

    private ClosedPositions closedPositions() {
        List<ClosedPositions.Fill> fills = db.sql("""
                        SELECT sec_code, action, quantity, result_r FROM paper_trade
                        ORDER BY filled_at, id
                        """)
                .query((rs, i) -> new ClosedPositions.Fill(rs.getString("sec_code"),
                        Action.valueOf(rs.getString("action")), rs.getBigDecimal("quantity"),
                        rs.getBigDecimal("result_r")))
                .list();
        return ClosedPositions.of(fills);
    }
}
