package io.github.signalbot.execution;

import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.TrailingLevels;
import io.github.signalbot.application.trigger.TrailingPolicy;
import io.github.signalbot.application.trigger.TrailingSnapshot;
import io.github.signalbot.application.trigger.TrailingState;
import io.github.signalbot.application.trigger.TriggerEvaluator;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.PaperFill;
import io.github.signalbot.domain.model.PriceSnapshot;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.MarketClock;
import io.github.signalbot.domain.port.PaperWallet;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionResult.Outcome;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.FiredExitStore;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionGuardStore.StoredGuard;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.trigger.ContextAssembler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Confirmation-gated execution. A verdict/exit becomes a PENDING row and a
 * prompt; the paper wallet is applied only on FILL, at the operator's price.
 */
@Service
public class ExecutionService {

    private static final Logger LOG = LoggerFactory.getLogger(ExecutionService.class);
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    /** Scale of the trailing columns of {@code position_guards} (V7: {@code NUMERIC(20, 6)}). */
    private static final int GUARD_COLUMN_SCALE = 6;
    /**
     * The oldest last trade a BUY may be filled at (AUTO-20261213-1): the verdict's own TTL. An older trade (a halt, a
     * thin feed, the first seconds after the open) is treated as no price. SELLs are not limited.
     */
    static final Duration MAX_BUY_LAST_PRICE_AGE = Duration.ofMinutes(15);

    private final ExecutionStore store;
    private final PaperWallet paperWallet;
    private final ObjectProvider<ExecutionGateway> gateway;
    private final ExecutionProperties props;
    private final ExitGuard exitGuard;
    private final PositionGuardStore guardStore;
    private final TriggerEvaluator triggerEvaluator;
    private final ContextAssembler assembler;
    private final TransactionOperations tx;
    /** The paper positions, to tell a partial SELL from a full one; {@code null} = not wired (every SELL clears). */
    private final ObjectProvider<PositionStore> positions;
    /** The US market clock; {@code null} or no bean = AUTO fills a BUY whatever the hour (as before). */
    private final ObjectProvider<MarketClock> marketClock;
    /** Today's realized P&amp;L, for the daily loss stop at a BUY fill; {@code null} = not checked (as before). */
    private final ObjectProvider<DailyPnlStore> dailyPnl;
    /** The portfolio total, for the daily loss stop at a BUY fill; {@code null} = not checked (as before). */
    private final ObjectProvider<PortfolioReader> portfolioReader;
    /** The daily loss stop rule; {@code null} = not checked at the fill (as before). */
    private final RiskLimitEvaluator riskEvaluator;
    /** The wall clock every "now" of this class is read from. */
    private final Clock clock;
    /** D-013: exits that fired and have no SELL yet; {@code null} = not checked. */
    private final ObjectProvider<FiredExitStore> firedExits;
    /** While the US market is closed, how often a due exit reminder asks the clock again. */
    private static final Duration CLOSED_RECHECK = Duration.ofMinutes(1);
    /** Execution id -> when its next exit reminder is due (D-013). In memory: a restart may remind once too often. */
    private final Map<Long, Instant> nextReminder = new ConcurrentHashMap<>();

    public ExecutionService(ExecutionStore store, PaperWallet paperWallet, ObjectProvider<ExecutionGateway> gateway,
                            ExecutionProperties props, ExitGuard exitGuard, PositionGuardStore guardStore,
                            TriggerEvaluator triggerEvaluator, ContextAssembler assembler, TransactionOperations tx) {
        this(store, paperWallet, gateway, props, exitGuard, guardStore, triggerEvaluator, assembler, tx, null);
    }

    /**
     * As the other constructor, plus the paper positions: a SELL that leaves shares held keeps the stored guard and
     * the armed exit guard (the remaining shares keep their stop, D-002).
     */
    public ExecutionService(ExecutionStore store, PaperWallet paperWallet, ObjectProvider<ExecutionGateway> gateway,
                            ExecutionProperties props, ExitGuard exitGuard, PositionGuardStore guardStore,
                            TriggerEvaluator triggerEvaluator, ContextAssembler assembler, TransactionOperations tx,
                            ObjectProvider<PositionStore> positions) {
        this(store, paperWallet, gateway, props, exitGuard, guardStore, triggerEvaluator, assembler, tx, positions,
                null);
    }

    /**
     * As the other constructors, plus the market clock: in AUTO a BUY is not filled while the US market is closed
     * (or the clock cannot tell); it waits and expires at the timeout. SELLs are filled at any hour.
     */
    public ExecutionService(ExecutionStore store, PaperWallet paperWallet, ObjectProvider<ExecutionGateway> gateway,
                            ExecutionProperties props, ExitGuard exitGuard, PositionGuardStore guardStore,
                            TriggerEvaluator triggerEvaluator, ContextAssembler assembler, TransactionOperations tx,
                            ObjectProvider<PositionStore> positions, ObjectProvider<MarketClock> marketClock) {
        this(store, paperWallet, gateway, props, exitGuard, guardStore, triggerEvaluator, assembler, tx, positions,
                marketClock, null, null, null);
    }

    /**
     * As the other constructors, plus the daily loss stop at the fill (AUTO-20261212-6): a BUY confirmed after today's
     * realized loss reached the stop is refused, by operator reply and AUTO alike. SELLs are never checked.
     */
    public ExecutionService(ExecutionStore store, PaperWallet paperWallet, ObjectProvider<ExecutionGateway> gateway,
                            ExecutionProperties props, ExitGuard exitGuard, PositionGuardStore guardStore,
                            TriggerEvaluator triggerEvaluator, ContextAssembler assembler, TransactionOperations tx,
                            ObjectProvider<PositionStore> positions, ObjectProvider<MarketClock> marketClock,
                            ObjectProvider<DailyPnlStore> dailyPnl, ObjectProvider<PortfolioReader> portfolioReader,
                            RiskLimitEvaluator riskEvaluator) {
        this(store, paperWallet, gateway, props, exitGuard, guardStore, triggerEvaluator, assembler, tx, positions,
                marketClock, dailyPnl, portfolioReader, riskEvaluator, Clock.systemUTC());
    }

    /**
     * As the other constructors, plus the wall clock (the {@code Clock} bean of {@code ClockConfig}): every "now" of
     * this class (push, skip, sweep age, fill, failure stamps, last-price age) is read from it, so tests can fix it.
     */
    public ExecutionService(ExecutionStore store, PaperWallet paperWallet, ObjectProvider<ExecutionGateway> gateway,
                            ExecutionProperties props, ExitGuard exitGuard, PositionGuardStore guardStore,
                            TriggerEvaluator triggerEvaluator, ContextAssembler assembler, TransactionOperations tx,
                            ObjectProvider<PositionStore> positions, ObjectProvider<MarketClock> marketClock,
                            ObjectProvider<DailyPnlStore> dailyPnl, ObjectProvider<PortfolioReader> portfolioReader,
                            RiskLimitEvaluator riskEvaluator, Clock clock) {
        this(store, paperWallet, gateway, props, exitGuard, guardStore, triggerEvaluator, assembler, tx, positions,
                marketClock, dailyPnl, portfolioReader, riskEvaluator, clock, null);
    }

    /** As the other constructors, plus the fired exits: no BUY while one of its symbol has no SELL (D-013). */
    @Autowired
    public ExecutionService(ExecutionStore store, PaperWallet paperWallet, ObjectProvider<ExecutionGateway> gateway,
                            ExecutionProperties props, ExitGuard exitGuard, PositionGuardStore guardStore,
                            TriggerEvaluator triggerEvaluator, ContextAssembler assembler, TransactionOperations tx,
                            ObjectProvider<PositionStore> positions, ObjectProvider<MarketClock> marketClock,
                            ObjectProvider<DailyPnlStore> dailyPnl, ObjectProvider<PortfolioReader> portfolioReader,
                            RiskLimitEvaluator riskEvaluator, Clock clock, ObjectProvider<FiredExitStore> firedExits) {
        this.firedExits = firedExits;
        this.store = store;
        this.paperWallet = paperWallet;
        this.gateway = gateway;
        this.props = props;
        this.exitGuard = exitGuard;
        this.guardStore = guardStore;
        this.triggerEvaluator = triggerEvaluator;
        this.assembler = assembler;
        this.tx = tx;
        this.positions = positions;
        this.marketClock = marketClock;
        this.dailyPnl = dailyPnl;
        this.portfolioReader = portfolioReader;
        this.riskEvaluator = riskEvaluator;
        this.clock = clock;
    }

    /** Submit without sizing facts (exits, SELLs). */
    public long submit(Verdict verdict, ExecutionSource source, BigDecimal refPrice) {
        return submit(verdict, source, refPrice, null);
    }

    /** Submit a verdict; {@code sizing} is stored with the PENDING row, or {@code null} when there is none. */
    public long submit(Verdict verdict, ExecutionSource source, BigDecimal refPrice, SizingInfo sizing) {
        return submit(verdict, source, refPrice, sizing, null);
    }

    /**
     * Submit a verdict with a suggested limit price (a trailing exit, D-004: breakout − spread). The limit is
     * stored with the PENDING row before the prompt goes out, so the prompt can show it; {@code sizing} and
     * {@code limitPrice} may each be {@code null}.
     */
    public long submit(Verdict verdict, ExecutionSource source, BigDecimal refPrice, SizingInfo sizing,
                       BigDecimal limitPrice) {
        Instant now = Instant.now(clock);
        long id;
        if (limitPrice != null) {
            id = store.insertPending(verdict.symbol(), verdict.action(), source, verdict.quantity(),
                    verdict.stop(), verdict.takeProfit(), refPrice, now, sizing, limitPrice);
        } else if (sizing == null) {
            id = store.insertPending(verdict.symbol(), verdict.action(), source, verdict.quantity(),
                    verdict.stop(), verdict.takeProfit(), refPrice, now);
        } else {
            id = store.insertPending(verdict.symbol(), verdict.action(), source, verdict.quantity(),
                    verdict.stop(), verdict.takeProfit(), refPrice, now, sizing);
        }
        ExecutionGateway gw = gateway.getIfAvailable();
        if (gw != null) {
            gw.promptExecution(id, verdict.symbol(), verdict.action(), verdict.quantity(), refPrice);
        } else {
            LOG.info("Execution {} PENDING ({} {} x{}); no confirmation channel", id,
                    verdict.action(), verdict.symbol(), verdict.quantity());
        }
        return id;
    }

    /** The executions still waiting for the operator or the AUTO fill, oldest first. */
    public List<ExecutionRow> pending() {
        return store.findPending();
    }

    public Optional<ExecutionState> state(long id) {
        return store.find(id).map(ExecutionRow::state);
    }

    public ExecutionResult fill(long id, BigDecimal fillPrice) {
        Optional<ExecutionRow> row = store.find(id);
        if (row.isEmpty() || row.get().state() != ExecutionState.PENDING) {
            return unchanged(id, row);
        }
        return applyFill(row.get(), fillPrice);
    }

    /** Fill at the current last price (operator replied "ok", or AUTO mode). */
    public ExecutionResult fillAtLastPrice(long id) {
        Optional<ExecutionRow> row = store.find(id);
        if (row.isEmpty() || row.get().state() != ExecutionState.PENDING) {
            return unchanged(id, row);
        }
        PriceSnapshot snapshot = assembler.snapshot(row.get().symbol());
        if (snapshot == null || snapshot.last() == null) {
            LOG.warn("No last price for {}; cannot fill execution {}", row.get().symbol(), id);
            return new ExecutionResult(id, Outcome.NO_PRICE, ExecutionState.PENDING, null, null);
        }
        if (row.get().action() == Action.BUY && snapshot.ts() != null) {
            Duration priceAge = Duration.between(snapshot.ts(), Instant.now(clock));
            if (priceAge.compareTo(MAX_BUY_LAST_PRICE_AGE) > 0) {
                LOG.warn("Last trade of {} is {} old (over {}); not filling BUY execution {} at it",
                        row.get().symbol(), priceAge, MAX_BUY_LAST_PRICE_AGE, id);
                return new ExecutionResult(id, Outcome.NO_PRICE, ExecutionState.PENDING, null, null);
            }
        }
        return applyFill(row.get(), snapshot.last());
    }

    public ExecutionResult skip(long id, String reason) {
        Optional<ExecutionRow> before = store.find(id);
        if (store.markSkipped(id, reason, Instant.now(clock))) {
            String note = before.filter(this::unguardedExit).map(r -> unguardedSentence(r.symbol())).orElse(null);
            return new ExecutionResult(id, Outcome.SKIPPED, ExecutionState.SKIPPED, null, reason, note);
        }
        return unchanged(id, store.find(id));
    }

    /**
     * Whether resolving this row without a fill leaves its shares unguarded: a protective exit (its guard was already
     * disarmed and deleted by ExitGuardHandler) whose symbol the paper wallet still holds (AUTO-20261214-1).
     */
    private boolean unguardedExit(ExecutionRow row) {
        return row.source() == ExecutionSource.EXIT && stillHeld(row.symbol());
    }

    private static String unguardedSentence(String symbol) {
        return symbol + " is now held without a stop or trailing exit; it is not guarded until a new BUY is filled.";
    }

    public void sweep() {
        Instant now = Instant.now(clock);
        Boolean usOpen = null; // asked at most once per sweep, and only for a BUY due for the AUTO fill
        List<ExecutionRow> pendingRows = store.findPending();
        nextReminder.keySet().retainAll(pendingRows.stream().map(ExecutionRow::id).collect(Collectors.toSet()));
        for (ExecutionRow row : pendingRows) {
            Duration age = Duration.between(row.pushedAt(), now);
            boolean autoDue = props.mode() == ExecutionMode.AUTO && age.compareTo(props.autoFillDelay()) >= 0;
            if (autoDue && row.action() == Action.BUY) {
                if (usOpen == null) {
                    usOpen = usMarketOpen(now);
                }
                if (!usOpen) {
                    // A BUY waits for the open (no stale after-hours fill) and expires at the timeout, as MANUAL.
                    if (age.compareTo(props.timeout()) >= 0 && store.markExpired(row.id(), now)) {
                        LOG.info("Execution {} EXPIRED: US market closed until the timeout ({} {} x{})", row.id(),
                                row.action(), row.symbol(), row.quantity());
                    }
                    continue;
                }
            }
            if (autoDue) {
                ExecutionResult result = fillAtLastPrice(row.id());
                boolean noPriceAtTimeout = result.outcome() == Outcome.NO_PRICE
                        && age.compareTo(props.timeout()) >= 0;
                if (noPriceAtTimeout && row.source() == ExecutionSource.EXIT) {
                    // A protective exit has no guard left behind it (ExitGuardHandler disarmed and deleted it):
                    // keep retrying until a price comes instead of leaving the position unguarded.
                    LOG.warn("Exit {} for {} still has no price after {}; kept PENDING", row.id(), row.symbol(),
                            age);
                } else if (noPriceAtTimeout) {
                    // No price until the timeout: expire like MANUAL does, never fill hours later.
                    if (store.markExpired(row.id(), now)) {
                        LOG.info("Execution {} EXPIRED: no price until the timeout ({} {} x{})", row.id(),
                                row.action(), row.symbol(), row.quantity());
                    }
                } else if (result.outcome() != Outcome.FILLED) {
                    LOG.info("AUTO fill of execution {}: {}", row.id(), result.message());
                    if (result.exitKept()) {
                        remindExit(row, age, now);
                    }
                }
            } else if (props.mode() == ExecutionMode.MANUAL && row.source() == ExecutionSource.EXIT
                    && heldOrUnknown(row.symbol())) {
                // D-013: the fired guard is gone, so this row is all that protects the shares. It never expires.
                remindExit(row, age, now);
            } else if (age.compareTo(props.timeout()) >= 0 && store.markExpired(row.id(), now)) {
                LOG.info("Execution {} EXPIRED ({} {} x{})", row.id(), row.action(), row.symbol(), row.quantity());
            }
        }
    }

    /**
     * Prompts again for an unconfirmed protective exit every {@code signalbot.execution.exit-reminder} while the US
     * market is open (D-013). Outside US hours the operator could not sell, so the reminder waits for the open; a
     * market clock that is missing or fails counts as open. A failed reminder is logged and tried at the next one.
     */
    private void remindExit(ExecutionRow row, Duration age, Instant now) {
        Instant due = nextReminder.getOrDefault(row.id(), row.pushedAt().plus(props.exitReminder()));
        if (now.isBefore(due)) {
            return;
        }
        if (usMarketKnownClosed(now)) {
            nextReminder.put(row.id(), now.plus(CLOSED_RECHECK));
            return;
        }
        nextReminder.put(row.id(), now.plus(props.exitReminder()));
        LOG.warn("Exit {} not confirmed after {} min: {}", row.id(), age.toMinutes(), unguardedSentence(row.symbol()));
        try {
            ExecutionGateway gw = gateway.getIfAvailable();
            if (gw != null) {
                PriceSnapshot snapshot = assembler.snapshot(row.symbol());
                gw.remindExit(row.id(), row.symbol(), row.action(), row.quantity(), row.refPrice(),
                        snapshot == null ? null : snapshot.last(), age);
            }
        } catch (RuntimeException e) {
            LOG.warn("Reminder of exit {} for {} failed: {}", row.id(), row.symbol(), e.toString());
        }
    }

    /** As {@link #stillHeld(String)}, but a failed read counts as held: an exit is never dropped on a guess. */
    private boolean heldOrUnknown(String symbol) {
        try {
            return stillHeld(symbol);
        } catch (RuntimeException e) {
            LOG.warn("Cannot read the position of {} ({}); its exit stays PENDING", symbol, e.toString());
            return true;
        }
    }

    /** Whether the clock says the US market is closed; {@code false} without a clock or when it fails. */
    private boolean usMarketKnownClosed(Instant now) {
        MarketClock market = marketClock == null ? null : marketClock.getIfAvailable();
        if (market == null) {
            return false;
        }
        try {
            return !market.isOpen(Venue.US, now);
        } catch (RuntimeException e) {
            LOG.warn("Market clock failed ({}); reminding of the unconfirmed exit anyway", e.toString());
            return false;
        }
    }

    /**
     * Whether AUTO may fill a BUY now: {@code true} without a clock bean (as before); otherwise the clock's answer for
     * the US venue, and {@code false} when the clock throws (not filled now; the next sweep asks again).
     */
    private boolean usMarketOpen(Instant now) {
        MarketClock market = marketClock == null ? null : marketClock.getIfAvailable();
        if (market == null) {
            return true;
        }
        try {
            return market.isOpen(Venue.US, now);
        } catch (RuntimeException e) {
            LOG.warn("Market clock failed ({}); AUTO does not fill BUYs in this sweep", e.toString());
            return false;
        }
    }

    /**
     * PENDING -> FILLED, the paper trade, the fee and the persisted guard commit
     * together or not at all. The conditional update decides the race between a
     * Telegram reply and the AUTO sweeper: the loser sees 0 rows and books nothing;
     * the unique execution_id on paper_trade backs this up.
     */
    private ExecutionResult applyFill(ExecutionRow row, BigDecimal fillPrice) {
        Instant now = Instant.now(clock);
        String overCap = overHardCap(row, fillPrice);
        if (overCap != null) {
            LOG.warn("BUY {} (execution {}) not filled: {}", row.symbol(), row.id(), overCap);
            if (!store.markFailed(row.id(), overCap, now)) {
                return unchanged(row.id(), store.find(row.id()));
            }
            return new ExecutionResult(row.id(), Outcome.FAILED, ExecutionState.FAILED, null, overCap);
        }
        long latencyMs = Duration.between(row.pushedAt(), now).toMillis();
        Verdict verdict = new Verdict(row.symbol(), row.action(), row.quantity(), fillPrice,
                row.stop(), row.takeProfit(), 1.0, "manual fill", now.plus(Duration.ofMinutes(15)));
        if (row.action() == Action.BUY && row.stop() != null && fillPrice.compareTo(row.stop()) <= 0) {
            return fillAtOrBelowStop(row, fillPrice, now);
        }
        if (row.action() == Action.BUY) {
            // Before the PENDING check: an exit leaves fired_exits only after its SELL is PENDING.
            if (exitWithoutSell(row)) {
                return refuseBuy(row, "a protective exit of " + row.symbol()
                        + " fired and its SELL is being created", now);
            }
            Optional<ExecutionRow> exit = pendingExitBeforeFill(row);
            if (exit.isPresent()) {
                return fillWhileExitPending(row, exit.get(), now);
            }
            BigDecimal kept = keptStopBeforeFill(row);
            if (kept != null && fillPrice.compareTo(kept) <= 0) {
                return fillAtOrBelowKeptStop(row, fillPrice, kept, now);
            }
            String lossStop = dailyLossStopBeforeFill(row);
            if (lossStop != null) {
                return refuseBuy(row, lossStop, now);
            }
        }
        Applied applied;
        try {
            applied = tx.execute(status -> {
                if (!store.markFilled(row.id(), fillPrice, row.quantity(), now, latencyMs)) {
                    return null;
                }
                // Read before the wallet books this BUY: afterwards the position is held by this very fill.
                List<StoredGuard> heldGuards = row.action() == Action.BUY ? guardsOfHeld(row.symbol()) : List.of();
                PaperFill f = paperWallet.applyAt(verdict, fillPrice, row.id());
                // markFilled above is the race guard; the wallet decides the booked quantity (a SELL is capped at
                // the held position, D-003), so the row gets that quantity, not the requested one.
                store.setFillQuantity(row.id(), f.quantity());
                store.recordFee(row.id(), f.feeBreakdown());
                if (row.action() == Action.BUY) {
                    BigDecimal stop = stopNeverLowered(row, heldGuards);
                    BigDecimal addOnRisk = row.sizing() == null ? null : row.sizing().riskKzt();
                    Optional<StoredGuard> held = heldTrailing(row.symbol(), heldGuards);
                    if (held.isPresent()) {
                        return keepHeldTrailing(row, stop, held.get(), addOnRisk, f);
                    }
                    TrailingLevels levels = trailingFor(row, fillPrice, stop);
                    guardStore.upsert(row.symbol(), stop, row.takeProfit());
                    guardStore.saveTrailing(row.symbol(), levels, addOnRisk);
                    return new Applied(stop, levels, false, null, f);
                }
                if (stillHeld(row.symbol())) {
                    LOG.info("SELL {} (execution {}) filled {} of the position; shares remain, keeping their stop "
                            + "and exit guard", row.symbol(), row.id(), f.quantity());
                    return new Applied(null, null, true, null, f);
                }
                guardStore.delete(row.symbol());
                return new Applied(null, null, false, null, f);
            });
        } catch (RuntimeException e) {
            return failed(row, e);
        }
        if (applied == null) {
            return unchanged(row.id(), store.find(row.id()));
        }
        triggerEvaluator.setReferencePrice(row.symbol(), fillPrice, now);
        if (row.action() == Action.BUY && applied.keptState() != null) {
            TrailingState kept = applied.keptState();
            exitGuard.restore(row.symbol(), applied.stop(), applied.trailing(), kept.best(), kept.activated());
        } else if (row.action() == Action.BUY && applied.trailing() != null) {
            exitGuard.armTrailing(row.symbol(), applied.stop(), applied.trailing());
        } else if (row.action() == Action.BUY) {
            // No fixed take-profit is armed any more (D-004); Claude's takeProfit stays on the execution for review.
            exitGuard.arm(row.symbol(), applied.stop(), null);
        } else if (!applied.guardKept()) {
            exitGuard.disarm(row.symbol());
        }
        return new ExecutionResult(row.id(), Outcome.FILLED, ExecutionState.FILLED, fillPrice, null, null,
                applied.fill(), row.quantity());
    }

    /**
     * Why a BUY fill at {@code fillPrice} would risk more than the D-003 hard cap, or {@code null} when it does not (or
     * cannot be told). The BUY was sized for {@code riskPerShare} = 1R; filled more than
     * {@code riskPerShare × cap ÷ risk} above the execution's own stop, the same quantity risks more than the cap.
     * A row without a stop or sizing facts, and every SELL, are not checked.
     */
    private static String overHardCap(ExecutionRow row, BigDecimal fillPrice) {
        if (row.action() != Action.BUY || row.stop() == null || row.sizing() == null
                || row.sizing().riskPerShare() == null) {
            return null;
        }
        RiskLimits limits = RiskLimits.defaults();
        BigDecimal max = row.sizing().riskPerShare().multiply(limits.riskPerTradeCapPct())
                .divide(limits.riskPerTradePct(), 10, RoundingMode.HALF_UP);
        if (fillPrice.subtract(row.stop()).compareTo(max) <= 0) {
            return null;
        }
        String cap = limits.riskPerTradeCapPct().movePointRight(2).stripTrailingZeros().toPlainString() + "%";
        return "fill " + fillPrice + " risks more than the " + cap + " hard cap (stop " + row.stop() + ")";
    }

    /**
     * The trailing take-profit of a BUY filled at {@code fillPrice}: the D-004 rule of {@link TrailingPolicy}, with
     * the ATR of the execution's sizing facts. {@code null} (stop only) when the policy gives none.
     */
    private static TrailingLevels trailingFor(ExecutionRow row, BigDecimal fillPrice, BigDecimal stop) {
        BigDecimal atr = row.sizing() == null ? null : row.sizing().atr();
        Optional<TrailingLevels> levels = TrailingPolicy.forFill(fillPrice, stop, atr);
        if (levels.isEmpty()) {
            LOG.info("BUY {} (execution {}) filled at {} with stop {} and ATR {}: no trailing take-profit "
                    + "(needs an ATR above zero and a fill above the stop); arming the stop only", row.symbol(),
                    row.id(), fillPrice, stop, atr);
        }
        return levels.orElse(null);
    }

    /**
     * The stop of a BUY fill: the execution's stop, unless the symbol already has a stored guard with a higher stop
     * (an add-on BUY of a held position). The rule itself is {@link StopNeverLowered}; {@code heldGuards} come from
     * {@link #guardsOfHeld(String)}.
     */
    private BigDecimal stopNeverLowered(ExecutionRow row, List<StoredGuard> heldGuards) {
        BigDecimal kept = StopNeverLowered.keptStop(row.symbol(), row.stop(), heldGuards).orElse(null);
        if (kept == null) {
            return row.stop();
        }
        LOG.info("BUY {} (execution {}): keeping the held position's stop {} instead of the lower new stop {} "
                + "(the stop is never moved down)", row.symbol(), row.id(), kept, row.stop());
        return kept;
    }

    /**
     * Whether the paper wallet still holds shares of {@code symbol} after a SELL (a partial SELL, D-003). Read inside
     * the fill transaction, after the wallet booked the SELL, or after an exit was skipped or expired unfilled.
     * {@code false} when no position store is wired.
     */
    private boolean stillHeld(String symbol) {
        PositionStore positionStore = positions == null ? null : positions.getIfAvailable();
        if (positionStore == null) {
            return false;
        }
        return positionStore.find(symbol).map(p -> p.quantity() != null && p.quantity().signum() > 0).orElse(false);
    }

    /**
     * The stored guards a BUY of {@code symbol} may keep a stop or trailing state from: all of them when the symbol is
     * held (or no position store is wired, as before AUTO-20261220-12), none when the position store holds no shares
     * of it. A guard row that outlived its position (closed outside the bot) is not "the held position": the BUY is
     * then a first BUY and arms its own stop, levels and 1R. Read before the wallet books the BUY; a failed read
     * throws (D-001).
     */
    private List<StoredGuard> guardsOfHeld(String symbol) {
        PositionStore positionStore = positions == null ? null : positions.getIfAvailable();
        if (positionStore != null && !positionStore.find(symbol)
                .map(p -> p.quantity() != null && p.quantity().signum() > 0).orElse(false)) {
            return List.of();
        }
        return guardStore.findAllGuards();
    }

    /**
     * What a committed fill armed: a BUY's stop and trailing levels (both {@code null} for a SELL);
     * {@code guardKept} when a partial SELL left the guard as it was; {@code keptState} the held position's trailing
     * state an add-on BUY kept ({@code null} when the trailing exit was armed fresh, or for a SELL); {@code fill} what
     * the paper wallet booked, reported to the operator (AUTO-20261204-1).
     */
    private record Applied(BigDecimal stop, TrailingLevels trailing, boolean guardKept, TrailingState keptState,
                           PaperFill fill) {
    }

    /**
     * The stored guard of {@code symbol} when it already has trailing levels (an add-on BUY of a held position whose
     * trailing take-profit is armed), else empty.
     */
    private Optional<StoredGuard> heldTrailing(String symbol, List<StoredGuard> heldGuards) {
        return heldGuards.stream()
                .filter(g -> symbol.equals(g.secCode()) && g.trailing() != null)
                .findFirst();
    }

    /**
     * An add-on BUY of a position with an armed trailing take-profit keeps the held trailing levels and their state
     * (best price, activation): it does not re-arm them from the add-on's fill (AUTO-20261201-23). Only the stop may
     * move, and only up ({@link StopNeverLowered}). The guard's {@code risk_kzt} becomes the sum of the held and the
     * add-on's 1R ({@code null} when either is unknown).
     */
    private Applied keepHeldTrailing(ExecutionRow row, BigDecimal stop, StoredGuard held, BigDecimal addOnRisk,
                                     PaperFill fill) {
        TrailingLevels levels = held.trailing();
        TrailingState state = heldState(row.symbol(), held);
        BigDecimal risk = held.riskKzt() == null || addOnRisk == null ? null : held.riskKzt().add(addOnRisk);
        guardStore.upsert(row.symbol(), stop, row.takeProfit());
        guardStore.saveTrailing(row.symbol(), levels, risk);
        if (state.activated()) {
            guardStore.saveTrailingState(row.symbol(), new TrailingSnapshot(levels, state.best(), true));
        }
        LOG.info("BUY {} (execution {}): add-on keeps the held trailing take-profit (activation {}, activated {}, "
                + "best {}) instead of re-arming it from the fill", row.symbol(), row.id(), levels.activation(),
                state.activated(), state.best());
        return new Applied(stop, levels, false, state, fill);
    }

    /**
     * The held trailing state: the armed guard's own (the freshest best price) when it tracks the stored levels,
     * else the stored state; an inconsistent stored state counts as not activated (as {@code GuardLoader} arms it).
     */
    private TrailingState heldState(String symbol, StoredGuard held) {
        Optional<TrailingSnapshot> armed = exitGuard.snapshot(symbol)
                .filter(s -> sameLevels(s.levels(), held.trailing()));
        if (armed.isPresent()) {
            return armed.get().state();
        }
        try {
            return new TrailingState(held.best(), held.activated());
        } catch (IllegalArgumentException e) {
            return new TrailingState(null, false);
        }
    }

    /**
     * Whether the armed levels are the stored row's, matched as {@code PositionGuardStore.saveTrailingState(String,
     * TrailingSnapshot)} matches them: activation and offset at the columns' scale (V7: {@code NUMERIC(20, 6)}), so
     * in-memory levels with more decimals than the row still match their own row.
     */
    private static boolean sameLevels(TrailingLevels armed, TrailingLevels stored) {
        return atColumnScale(armed.activation()).compareTo(stored.activation()) == 0
                && atColumnScale(armed.offset()).compareTo(stored.offset()) == 0;
    }

    private static BigDecimal atColumnScale(BigDecimal value) {
        return value.setScale(GUARD_COLUMN_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * A BUY whose fill price is at or below the execution's own stop is refused (D-002: a stop above the entry is
     * no stop): nothing is booked, no guard is stored or armed, and the row is marked FAILED.
     */
    private ExecutionResult fillAtOrBelowStop(ExecutionRow row, BigDecimal fillPrice, Instant now) {
        String reason = "fill " + fillPrice + " at or below the stop " + row.stop();
        LOG.warn("BUY {} (execution {}) refused: {}", row.symbol(), row.id(), reason);
        if (!store.markFailed(row.id(), reason, now)) {
            return unchanged(row.id(), store.find(row.id()));
        }
        return new ExecutionResult(row.id(), Outcome.FAILED, ExecutionState.FAILED, null, reason);
    }

    /**
     * The held position's stop an add-on BUY would keep ({@link StopNeverLowered}), read before the fill; {@code null}
     * when there is none or the guard read fails (then the fill goes on as before and the read inside the fill
     * decides).
     */
    private BigDecimal keptStopBeforeFill(ExecutionRow row) {
        try {
            return StopNeverLowered.keptStop(row.symbol(), row.stop(), guardsOfHeld(row.symbol())).orElse(null);
        } catch (RuntimeException e) {
            LOG.warn("BUY {} (execution {}): cannot read the stored guards or the position before the fill ({}); not checking the "
                    + "kept stop", row.symbol(), row.id(), e.toString());
            return null;
        }
    }

    /**
     * Whether an exit of the BUY's symbol fired and has no SELL yet (D-013). Filling the BUY would arm its own, lower
     * stop for the whole position and the fired exit would be dropped for it.
     */
    private boolean exitWithoutSell(ExecutionRow row) {
        FiredExitStore fired = firedExits == null ? null : firedExits.getIfAvailable();
        if (fired == null) {
            return false;
        }
        try {
            return fired.waiting(row.symbol());
        } catch (RuntimeException e) {
            LOG.warn("BUY {} (execution {}): cannot read the fired exits before the fill ({}); not checking them",
                    row.symbol(), row.id(), e.toString());
            return false;
        }
    }

    /**
     * The first PENDING protective exit (an {@link ExecutionSource#EXIT} SELL) of the BUY's symbol, read before the
     * fill; empty when there is none or the read fails (then the fill goes on as before). The fired exit already
     * deleted the stored guard, so {@link StopNeverLowered} would find no kept stop (AUTO-20261211-17).
     */
    private Optional<ExecutionRow> pendingExitBeforeFill(ExecutionRow row) {
        try {
            return store.findPending().stream()
                    .filter(p -> p.id() != row.id() && p.action() == Action.SELL
                            && p.source() == ExecutionSource.EXIT && row.symbol().equals(p.symbol()))
                    .findFirst();
        } catch (RuntimeException e) {
            LOG.warn("BUY {} (execution {}): cannot read the PENDING executions before the fill ({}); not checking "
                    + "for a PENDING protective exit", row.symbol(), row.id(), e.toString());
            return Optional.empty();
        }
    }

    /**
     * A BUY confirmed while a protective exit of the same symbol is PENDING is refused (D-002, AUTO-20261211-17):
     * the fired stop's guard is gone, so the fill would arm the BUY's own, lower stop for the whole position. Nothing
     * is booked, no guard is stored or armed, and the row is marked FAILED.
     */
    private ExecutionResult fillWhileExitPending(ExecutionRow row, ExecutionRow exit, Instant now) {
        String reason = "a protective exit of " + row.symbol() + " is PENDING (execution " + exit.id() + ")";
        LOG.warn("BUY {} (execution {}) refused: {}", row.symbol(), row.id(), reason);
        if (!store.markFailed(row.id(), reason, now)) {
            return unchanged(row.id(), store.find(row.id()));
        }
        return new ExecutionResult(row.id(), Outcome.FAILED, ExecutionState.FAILED, null, reason);
    }

    /**
     * An add-on BUY whose fill price is at or below the held position's kept stop is refused (D-002: the whole
     * position would get a stop above its entry, and the next tick would sell all of it): nothing is booked, no
     * guard is stored or armed, and the row is marked FAILED.
     */
    private ExecutionResult fillAtOrBelowKeptStop(ExecutionRow row, BigDecimal fillPrice, BigDecimal kept,
                                                  Instant now) {
        String reason = "fill " + fillPrice + " at or below the kept stop " + kept + " of the held position";
        LOG.warn("BUY {} (execution {}) refused: {}", row.symbol(), row.id(), reason);
        if (!store.markFailed(row.id(), reason, now)) {
            return unchanged(row.id(), store.find(row.id()));
        }
        return new ExecutionResult(row.id(), Outcome.FAILED, ExecutionState.FAILED, null, reason);
    }

    /**
     * Why a BUY may not be filled under the daily loss stop (AUTO-20261212-6), or {@code null} when it may (or the
     * check is not wired). The portfolio is read only on a loss day. A failed read refuses the BUY: the limit lives in
     * code and an unchecked limit is not a pass.
     */
    private String dailyLossStopBeforeFill(ExecutionRow row) {
        DailyPnlStore pnlStore = dailyPnl == null ? null : dailyPnl.getIfAvailable();
        PortfolioReader reader = portfolioReader == null ? null : portfolioReader.getIfAvailable();
        if (riskEvaluator == null || pnlStore == null || reader == null) {
            return null;
        }
        try {
            BigDecimal realized = pnlStore.realizedOn(LocalDate.now(ALMATY));
            if (realized == null || realized.signum() >= 0) {
                return null;
            }
            BigDecimal total = reader.read().totalValueKzt();
            if (!riskEvaluator.dailyLossStopHit(realized, total)) {
                return null;
            }
            return "daily loss stop hit (realized today " + realized.toPlainString() + " KZT of total "
                    + total.toPlainString() + " KZT): new BUYs blocked until next day";
        } catch (RuntimeException e) {
            LOG.warn("BUY {} (execution {}): cannot check the daily loss stop before the fill ({})", row.symbol(),
                    row.id(), e.toString());
            return "the daily loss stop could not be checked (" + e.getClass().getSimpleName()
                    + "); new BUYs are refused until it can be";
        }
    }

    /** A BUY refused before the fill: nothing is booked, no guard is stored or armed, and the row is marked FAILED. */
    private ExecutionResult refuseBuy(ExecutionRow row, String reason, Instant now) {
        LOG.warn("BUY {} (execution {}) refused: {}", row.symbol(), row.id(), reason);
        if (!store.markFailed(row.id(), reason, now)) {
            return unchanged(row.id(), store.find(row.id()));
        }
        return new ExecutionResult(row.id(), Outcome.FAILED, ExecutionState.FAILED, null, reason);
    }

    private ExecutionResult failed(ExecutionRow row, RuntimeException e) {
        // The transaction rolled back. If someone else filled it meanwhile (unique
        // execution_id), report that; otherwise park it as FAILED so AUTO does not retry forever.
        Optional<ExecutionRow> current = store.find(row.id());
        if (current.isPresent() && current.get().state() != ExecutionState.PENDING) {
            return unchanged(row.id(), current);
        }
        // An exception without a message would otherwise reach the operator and the FAILED row as "null".
        String reason = e.getMessage() == null || e.getMessage().isBlank()
                ? e.getClass().getSimpleName() : e.getMessage();
        LOG.error("Paper apply failed for execution {} ({} {} x{}): {}", row.id(), row.action(), row.symbol(),
                row.quantity(), reason, e);
        if (row.source() == ExecutionSource.EXIT && heldOrUnknown(row.symbol())) {
            // D-013: its guard is gone, so a FAILED exit would leave the shares without any protection. AUTO tries
            // again at the next sweep, in MANUAL the operator is prompted again.
            return new ExecutionResult(row.id(), Outcome.FAILED, ExecutionState.PENDING, null, reason);
        }
        if (!store.markFailed(row.id(), reason, Instant.now(clock))) {
            return unchanged(row.id(), store.find(row.id()));
        }
        return new ExecutionResult(row.id(), Outcome.FAILED, ExecutionState.FAILED, null, reason);
    }

    private static ExecutionResult unchanged(long id, Optional<ExecutionRow> row) {
        return row.map(r -> new ExecutionResult(id, Outcome.NOT_PENDING, r.state(), null, null))
                .orElseGet(() -> new ExecutionResult(id, Outcome.NOT_FOUND, null, null, null));
    }
}
