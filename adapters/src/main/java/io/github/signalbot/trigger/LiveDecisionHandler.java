package io.github.signalbot.trigger;

import io.github.signalbot.application.risk.AtrWindow;
import io.github.signalbot.application.risk.BuySizing;
import io.github.signalbot.application.risk.EarningsBlackout;
import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.PositionSizer;
import io.github.signalbot.application.risk.RiskContext;
import io.github.signalbot.application.risk.RiskDecision;
import io.github.signalbot.application.risk.RiskLimitEvaluator;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.risk.SizeDecision;
import io.github.signalbot.application.risk.StopDecision;
import io.github.signalbot.application.risk.StopPolicy;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.CashBalance;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.EarningsEvent;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionEngine;
import io.github.signalbot.domain.port.DecisionFailedException;
import io.github.signalbot.domain.port.DecisionSkippedException;
import io.github.signalbot.domain.port.EarningsCalendar;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PriceHistory;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.SizingInfo;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.TradeQueryStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The live path: decide -> (BUY: earnings blackout, D-006 -> ATR -> stop -> size, D-002/D-003) -> enforce risk limits -> submit a
 * confirmation-gated execution. A BUY without a market price (no snapshot), without an ATR, without a usable stop
 * (D-007) or whose size is below one share is REJECTED and notified, never submitted with a guessed price, stop or
 * size. A SELL of a symbol not held is REJECTED ("nothing held to sell"); otherwise it keeps Claude's quantity floored
 * to whole shares (D-003; below one share is REJECTED) and the paper wallet caps it at the held quantity.
 */
@Component
public class LiveDecisionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(LiveDecisionHandler.class);
    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    /** Earnings dates are US exchange dates (D-006). */
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    /** Calendar days of earnings asked for; {@code TradingDays} never looks further ahead. */
    static final int EARNINGS_LOOKAHEAD_DAYS = 14;
    /** @deprecated use {@link AtrWindow#BARS}; kept because existing tests read it. */
    @Deprecated
    static final int ATR_BARS = AtrWindow.BARS;
    /** The live path trades US stocks only (Alpaca feeds, paper wallet default): USD prices, US fees. */
    private static final Ccy LIVE_CCY = Ccy.USD;
    private static final Venue LIVE_VENUE = Venue.US;

    private final ObjectProvider<DecisionEngine> decisionEngine;
    private final ContextAssembler assembler;
    private final RiskLimitEvaluator riskEvaluator;
    private final ObjectProvider<Notifier> notifier;
    private final TradeQueryStore tradeQuery;
    private final DailyPnlStore dailyPnl;
    private final FxConverter fx;
    private final ExecutionService executionService;
    private final ObjectProvider<PriceHistory> priceHistory;
    private final RiskLimits limits;
    private final BuySizing buySizing;
    private final FeeModel feeModel;
    private final int blackoutTradingDays;
    private final ObjectProvider<EarningsCalendar> earningsCalendar;
    private final Clock clock;
    private final Map<String, Verdict> lastVerdict = new ConcurrentHashMap<>();
    /**
     * AUTO-20261212-5: one verdict at a time reads the PENDING executions, checks the limits and submits, so two
     * verdicts handled on two threads cannot both pass the trade, position and cash limits.
     */
    private final Object tradeGate = new Object();

    public LiveDecisionHandler(ObjectProvider<DecisionEngine> decisionEngine, ContextAssembler assembler,
                               RiskLimitEvaluator riskEvaluator, ObjectProvider<Notifier> notifier,
                               TradeQueryStore tradeQuery, DailyPnlStore dailyPnl, FxConverter fx,
                               ExecutionService executionService) {
        this(decisionEngine, assembler, riskEvaluator, notifier, tradeQuery, dailyPnl, fx, executionService,
                null, RiskLimits.defaults(), null);
    }

    /**
     * @param priceHistory daily bars for ATR; an absent bean rejects every BUY with "no ATR"
     * @param limits       the same limits the {@code riskEvaluator} enforces (risk per trade, concentration)
     * @param feeModel     estimated round-trip fees; not used when a BUY is rejected before sizing
     */
    public LiveDecisionHandler(ObjectProvider<DecisionEngine> decisionEngine, ContextAssembler assembler,
                               RiskLimitEvaluator riskEvaluator, ObjectProvider<Notifier> notifier,
                               TradeQueryStore tradeQuery, DailyPnlStore dailyPnl, FxConverter fx,
                               ExecutionService executionService, ObjectProvider<PriceHistory> priceHistory,
                               RiskLimits limits, FeeModel feeModel) {
        this(decisionEngine, assembler, riskEvaluator, notifier, tradeQuery, dailyPnl, fx, executionService,
                priceHistory, limits, feeModel, RiskProperties.blackoutOff(), null, Clock.systemUTC());
    }

    /**
     * @param risk             the earnings blackout in trading days (D-006); 0 = off
     * @param earningsCalendar the symbol's earnings; an absent bean means no blackout (logged), a failing one
     *                         rejects the BUY (D-001)
     * @param clock            "today" for the blackout, taken in {@code America/New_York}
     */
    @Autowired
    public LiveDecisionHandler(ObjectProvider<DecisionEngine> decisionEngine, ContextAssembler assembler,
                               RiskLimitEvaluator riskEvaluator, ObjectProvider<Notifier> notifier,
                               TradeQueryStore tradeQuery, DailyPnlStore dailyPnl, FxConverter fx,
                               ExecutionService executionService, ObjectProvider<PriceHistory> priceHistory,
                               RiskLimits limits, FeeModel feeModel, RiskProperties risk,
                               ObjectProvider<EarningsCalendar> earningsCalendar, Clock clock) {
        this.decisionEngine = decisionEngine;
        this.assembler = assembler;
        this.riskEvaluator = riskEvaluator;
        this.notifier = notifier;
        this.tradeQuery = tradeQuery;
        this.dailyPnl = dailyPnl;
        this.fx = fx;
        this.executionService = executionService;
        this.priceHistory = priceHistory;
        this.limits = limits;
        this.buySizing = new BuySizing(new PositionSizer(limits));
        this.feeModel = feeModel;
        this.blackoutTradingDays = risk == null ? 0 : risk.earningsBlackoutTradingDays();
        this.earningsCalendar = earningsCalendar;
        this.clock = clock;
    }

    public void handle(TriggerSignal signal) {
        DecisionEngine engine = decisionEngine.getIfAvailable();
        if (engine == null) {
            LOG.info("Decision engine disabled; cannot run live dispatch for {}", signal.symbol());
            return;
        }
        String symbol = signal.symbol();
        DecisionContext ctx;
        Verdict verdict;
        try {
            ctx = assembler.assemble(symbol, signal.reason(), lastVerdict.get(symbol));
        } catch (RuntimeException e) {
            fail(symbol, "context unavailable (" + describe(e) + ")", e);
            return;
        }
        try {
            verdict = engine.decide(ctx);
        } catch (DecisionSkippedException e) {
            // D-014: the budget is used up and the operator was told once; no alert per trigger.
            LOG.info("No verdict asked for {}: {}", symbol, e.getMessage());
            return;
        } catch (DecisionFailedException e) {
            fail(symbol, "decision failed (" + describe(e) + ")", e);
            return;
        }
        lastVerdict.put(symbol, verdict);
        Instant now = Instant.now();

        // AUTO-20261210-7: a failure after the paid verdict (database, FX, submit) reaches the operator (D-001),
        // never escapes to the poller's WARN.
        try {
            if (!verdict.isTrade()) {
                notify(verdict, "HOLD");
                return;
            }
            // AUTO-20261212-5: read-check-submit is atomic across verdicts; the HOLD branch, the context and the
            // Claude call stay outside, so a slow Claude call never blocks another verdict.
            synchronized (tradeGate) {
                // Read once per verdict: PENDING executions count against the limits and the cash (AUTO-20261203-3).
                List<ExecutionRow> pending = executionService.pending();
                // AUTO-20261209-18: one waiting prompt per symbol and action; a second one would stack the risk
                // (1R + 1R and twice the concentration cap) or sell the same shares twice. The operator still has the
                // first prompt.
                Optional<ExecutionRow> same = samePending(symbol, verdict.action(), pending);
                if (same.isPresent()) {
                    reject(verdict, "a " + verdict.action() + " of " + symbol + " is already PENDING (execution "
                            + same.get().id() + ")");
                    return;
                }
                // AUTO-20261211-7: a stop or trailing exit already said "out" and its guard is deleted; a BUY now
                // would buy into the exit and its fill would arm a lower stop for the whole position (D-002).
                Optional<ExecutionRow> exit = verdict.action() == Action.BUY
                        ? pendingExit(symbol, pending) : Optional.empty();
                if (exit.isPresent()) {
                    reject(verdict, "a protective exit of " + symbol + " is PENDING (execution " + exit.get().id()
                            + ")");
                    return;
                }
                if (verdict.action() == Action.BUY) {
                    handleBuy(symbol, verdict, ctx, now, pending);
                    return;
                }
                Position held = findPosition(ctx.portfolio(), symbol);
                if (held == null || held.quantity() == null || held.quantity().signum() <= 0) {
                    // D-001: known before submitting, so a rejection with a reason, not a later FAILED fill
                    // (AUTO-20261205-13).
                    reject(verdict, "nothing held to sell");
                    return;
                }
                // AUTO-20261218-13: the SELL checks compare the USD market price with the held row's avg entry, which
                // is in the row's own currency; a known non-US/USD holding is refused. Null venue/currency passes.
                if ((held.venue() != null && held.venue() != LIVE_VENUE)
                        || (held.priceCurrency() != null && held.priceCurrency() != LIVE_CCY)) {
                    reject(verdict, "the live path trades US/USD only; " + symbol + " is held as " + held.venue()
                            + "/" + held.priceCurrency());
                    return;
                }
                // D-003 whole shares (AUTO-20261206-13): floor, never sell more than the model asked (D-009).
                BigDecimal whole = verdict.quantity().setScale(0, RoundingMode.FLOOR);
                if (whole.signum() <= 0) {
                    reject(verdict, "SELL quantity " + verdict.quantity().toPlainString() + " is below one share");
                    return;
                }
                Verdict sell = whole.compareTo(verdict.quantity()) == 0 ? verdict
                        : new Verdict(verdict.symbol(), verdict.action(), whole, verdict.entry(), verdict.stop(),
                                verdict.takeProfit(), verdict.confidence(), verdict.rationale(), verdict.expiresAt());
                // D-001 (AUTO-20261217-16): an unknown price is not 0 — a 0 ref price would pass as loss-cutting and
                // skip the daily trade count and the holding period.
                if (refPrice(sell, ctx).signum() <= 0) {
                    reject(verdict, "no reference price (no market data feed and Claude gave no entry)");
                    return;
                }
                if (!allowedByLimits(sell, ctx, now, pending)) {
                    return;
                }
                executionService.submit(sell, ExecutionSource.VERDICT, refPrice(sell, ctx));
            }
        } catch (RuntimeException e) {
            // AUTO-20261212-11: Claude did answer; say what it said and that no prompt will follow.
            fail(symbol, "Claude's " + verdict.action() + quantityLabel(verdict) + " was not handled ("
                    + describe(e) + "); nothing was submitted and this verdict is dropped", e);
        }
    }

    private static String quantityLabel(Verdict verdict) {
        BigDecimal quantity = verdict.quantity();
        return quantity == null ? "" : " x" + quantity.stripTrailingZeros().toPlainString();
    }

    /**
     * ATR -> stop -> size -> count limits -> submit with the sizing facts (D-002, D-003). The ATR is the context's
     * (the one Claude saw) when it carries a positive one; otherwise the daily bars are fetched as the fallback.
     */
    private void handleBuy(String symbol, Verdict verdict, DecisionContext ctx, Instant now,
                           List<ExecutionRow> pending) {
        if (ctx.snapshot() == null || ctx.snapshot().last() == null) {
            // D-001/D-009: the model's entry is not a market price; never size or stop a BUY from it.
            reject(verdict, "no market price (no market data feed)");
            return;
        }
        BigDecimal entry = refPrice(verdict, ctx);
        if (entry.signum() <= 0) {
            reject(verdict, "no entry price");
            return;
        }
        Position held = findPosition(ctx.portfolio(), symbol);
        if (held != null && (held.priceCurrency() != LIVE_CCY || held.venue() != LIVE_VENUE)) {
            // AUTO-20261217-15: sizing prices the entry in USD with US fees; a non-US/USD holding would be mis-sized.
            reject(verdict, "the live path trades US/USD only; " + symbol + " is held as " + held.venue() + "/"
                    + held.priceCurrency());
            return;
        }
        Optional<String> staleFx = fx.staleReason();
        if (staleFx.isPresent()) {
            // D-016: only sizing a new BUY asks how old the rate is; exits and SELLs never do.
            reject(verdict, staleFx.get());
            return;
        }
        Optional<String> blackout = earningsBlackout(symbol);
        if (blackout.isPresent()) {
            reject(verdict, blackout.get());
            return;
        }
        Optional<BigDecimal> atr;
        if (ctx.atr() != null && ctx.atr().signum() > 0) {
            // The ATR Claude saw in the prompt (same rule and bars as below, SB-011): one fetch, one ATR (#26).
            atr = Optional.of(ctx.atr());
        } else {
            PriceHistory history = priceHistory == null ? null : priceHistory.getIfAvailable();
            if (history == null) {
                reject(verdict, "no ATR: no price history configured");
                return;
            }
            try {
                List<DailyBar> bars = history.dailyBars(symbol, AtrWindow.BARS);
                atr = AtrWindow.atr(bars);
            } catch (SourceFailureException | RestClientException e) {
                LOG.warn("Price history failed for {}: {}", symbol, e.getMessage());
                reject(verdict, "no ATR: price history failed (" + describe(e) + ")");
                return;
            }
        }
        Optional<StopDecision> stopDecision = StopPolicy.forBuy(entry, verdict.stop(), atr);
        if (stopDecision.isEmpty()) {
            if (atr.isPresent() && atr.get().signum() > 0) {
                reject(verdict, "no usable stop: the stop would be at or below zero");
            } else {
                reject(verdict, "no ATR: not enough daily bars for ATR(" + AtrWindow.PERIOD + ")");
            }
            return;
        }
        StopDecision stop = stopDecision.get();

        Portfolio portfolio = ctx.portfolio();
        BigDecimal total = portfolio == null ? null : portfolio.totalValueKzt();
        if (total == null || total.signum() <= 0) {
            reject(verdict, "no portfolio value to size from: total value is missing or zero, so 1R (1% of total)"
                    + " cannot be computed");
            return;
        }
        SizeDecision size = size(symbol, verdict, ctx, entry, stop.stop(), total, pending);
        if (size.rejected()) {
            // AUTO-20261204-2: the old reason stays the prefix; the numbers behind it follow.
            reject(verdict, size.rejection() + ": "
                    + sizeRejectionDetail(size, symbol, verdict, ctx, entry, stop.stop(), total, pending));
            return;
        }
        BigDecimal quantity = BigDecimal.valueOf(size.quantity());
        if (verdict.quantity() != null && verdict.quantity().compareTo(quantity) > 0) {
            LOG.info("BUY {}: Claude's quantity {} lowered to {} (limited by {})", symbol, verdict.quantity(),
                    quantity, size.limitedBy());
        }
        // entry = the price the size was computed at, so the evaluator's concentration check sees the same notional
        // the cap was sized for (the size never exceeds the cap, D-003).
        Verdict sized = new Verdict(verdict.symbol(), verdict.action(), quantity, entry, stop.stop(),
                verdict.takeProfit(), verdict.confidence(), verdict.rationale(), verdict.expiresAt());
        if (!allowedByLimits(sized, ctx, now, pending)) {
            return;
        }
        SizingInfo sizing = new SizingInfo(stop.source(), stop.claudeStop(), stop.atr(), entry.subtract(stop.stop()),
                size.riskKzt(), verdict.quantity());
        executionService.submit(sized, ExecutionSource.VERDICT, entry, sizing);
    }

    /**
     * D-006: the rejection reason when the symbol reports earnings within the configured trading days, otherwise
     * empty. Off (0) or no calendar bean → no blackout; a failing calendar → rejected, never "no earnings" (D-001).
     */
    private Optional<String> earningsBlackout(String symbol) {
        if (blackoutTradingDays <= 0) {
            return Optional.empty();
        }
        EarningsCalendar calendar = earningsCalendar == null ? null : earningsCalendar.getIfAvailable();
        if (calendar == null) {
            LOG.info("No earnings calendar configured; earnings blackout skipped for BUY {}", symbol);
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(clock.withZone(NEW_YORK));
        List<EarningsEvent> events;
        try {
            events = calendar.upcoming(symbol, today, today.plusDays(EARNINGS_LOOKAHEAD_DAYS));
        } catch (RuntimeException e) {
            LOG.warn("Earnings calendar failed for {}: {}", symbol, e.getMessage());
            return Optional.of("earnings calendar unavailable (" + describe(e) + ")");
        }
        return EarningsBlackout.blocks(today, events, blackoutTradingDays);
    }

    /**
     * D-003 through {@link BuySizing} (D-010 §2), with one-leg fees from {@link FeeModel} for the US venue.
     */
    private SizeDecision size(String symbol, Verdict verdict, DecisionContext ctx, BigDecimal entry, BigDecimal stop,
                              BigDecimal total, List<ExecutionRow> pending) {
        Position held = findPosition(ctx.portfolio(), symbol);
        BigDecimal heldKzt = held == null || held.marketValueKzt() == null ? BigDecimal.ZERO : held.marketValueKzt();
        FeeFunction fees = (qty, notionalKzt) -> feeModel.compute(LIVE_VENUE, qty, notionalKzt).totalKzt();
        return buySizing.size(total, entry, stop, fx.rateOf(LIVE_CCY), verdict.quantity(), heldKzt,
                limits.maxSingleSymbolPct(), spendableKzt(ctx.cash(), pending), fees);
    }

    /**
     * AUTO-20261204-2: the inputs behind a size rejection, for the operator. Display only — the size itself is decided
     * by {@link BuySizing}; this repeats none of its arithmetic beyond the products it is shown.
     */
    private String sizeRejectionDetail(SizeDecision size, String symbol, Verdict verdict, DecisionContext ctx,
                                       BigDecimal entry, BigDecimal stop, BigDecimal total,
                                       List<ExecutionRow> pending) {
        BigDecimal rate = fx.rateOf(LIVE_CCY);
        return switch (size.limitedBy()) {
            case SizeDecision.CASH -> "free cash " + kzt(spendableKzt(ctx.cash(), pending)) + " KZT, one share costs "
                    + kzt(entry.multiply(rate)) + " KZT";
            case SizeDecision.CONCENTRATION -> {
                Position held = findPosition(ctx.portfolio(), symbol);
                BigDecimal heldKzt = held == null || held.marketValueKzt() == null
                        ? BigDecimal.ZERO : held.marketValueKzt();
                yield "cap " + kzt(total.multiply(limits.maxSingleSymbolPct())) + " KZT ("
                        + percent(limits.maxSingleSymbolPct()) + "% of total), already held " + kzt(heldKzt) + " KZT";
            }
            case SizeDecision.CLAUDE -> "Claude asked for "
                    + (verdict.quantity() == null ? "?" : price(verdict.quantity())) + " shares";
            default -> "1R budget " + kzt(total.multiply(limits.riskPerTradePct())) + " KZT ("
                    + percent(limits.riskPerTradePct()) + "% of " + kzt(total) + " KZT), one share risks "
                    + kzt(size.riskPerShareKzt()) + " KZT (entry " + price(entry) + " \u2212 stop " + price(stop)
                    + ", \u00d7 " + price(rate) + ")";
        };
    }

    private static String kzt(BigDecimal amount) {
        return amount.setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    private static String price(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static String percent(BigDecimal fraction) {
        return fraction.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString();
    }

    /**
     * Free cash in KZT across currencies, net of amounts reserved by open BUY orders and of every PENDING BUY
     * ({@code quantity × refPrice} in USD, the live currency), which would spend the same cash once filled.
     */
    private BigDecimal spendableKzt(List<CashBalance> cash, List<ExecutionRow> pending) {
        BigDecimal sum = BigDecimal.ZERO;
        for (CashBalance c : cash) {
            BigDecimal balanceKzt = c.balanceKzt() != null ? c.balanceKzt() : fx.toKzt(c.balance(), c.currency());
            sum = sum.add(balanceKzt).subtract(fx.toKzt(c.reservedByOpenBuyOrders(), c.currency()));
        }
        for (ExecutionRow row : pending) {
            if (row.action() == Action.BUY && row.quantity() != null && row.refPrice() != null) {
                sum = sum.subtract(fx.toKzt(row.quantity().multiply(row.refPrice()), LIVE_CCY));
            }
        }
        return sum;
    }

    /**
     * Symbols that a PENDING BUY would open as a new position: not held now and not the verdict's own symbol (the
     * evaluator already counts that one as the position this BUY opens). Distinct, so two PENDING BUYs of one symbol
     * are one position.
     */
    private static int pendingNewPositions(Portfolio portfolio, String symbol, List<ExecutionRow> pending) {
        Set<String> symbols = new HashSet<>();
        for (ExecutionRow row : pending) {
            if (row.action() == Action.BUY && !symbol.equals(row.symbol())
                    && findPosition(portfolio, row.symbol()) == null) {
                symbols.add(row.symbol());
            }
        }
        return symbols.size();
    }

    /** The first PENDING row of {@code symbol} with {@code action}, if any. */
    private static Optional<ExecutionRow> samePending(String symbol, Action action, List<ExecutionRow> pending) {
        return pending.stream()
                .filter(row -> row.action() == action && symbol.equals(row.symbol()))
                .findFirst();
    }

    /** The first PENDING protective exit (an {@link ExecutionSource#EXIT} SELL) of {@code symbol}, if any. */
    private static Optional<ExecutionRow> pendingExit(String symbol, List<ExecutionRow> pending) {
        return pending.stream()
                .filter(row -> row.action() == Action.SELL && row.source() == ExecutionSource.EXIT
                        && symbol.equals(row.symbol()))
                .findFirst();
    }

    private boolean allowedByLimits(Verdict verdict, DecisionContext ctx, Instant now, List<ExecutionRow> pending) {
        RiskDecision risk = riskEvaluator.evaluate(verdict, riskContext(verdict.symbol(), verdict, ctx, now, pending));
        if (!risk.allowed()) {
            reject(verdict, risk.message());
            return false;
        }
        return true;
    }

    private void reject(Verdict verdict, String reason) {
        LOG.info("REJECTED {} {}: {}", verdict.action(), verdict.symbol(), reason);
        notify(verdict, "REJECTED: " + reason);
    }

    private static BigDecimal refPrice(Verdict verdict, DecisionContext ctx) {
        if (ctx.snapshot() != null && ctx.snapshot().last() != null) {
            return ctx.snapshot().last();
        }
        return verdict.entry() != null ? verdict.entry() : BigDecimal.ZERO;
    }

    private RiskContext riskContext(String symbol, Verdict verdict, DecisionContext ctx, Instant now,
                                    List<ExecutionRow> pending) {
        Portfolio portfolio = ctx.portfolio();
        BigDecimal total = portfolio == null ? BigDecimal.ZERO : portfolio.totalValueKzt();
        Position held = findPosition(portfolio, symbol);
        BigDecimal unitPrice = verdict.entry() != null ? verdict.entry()
                : (ctx.snapshot() != null ? ctx.snapshot().last() : BigDecimal.ZERO);
        BigDecimal orderNotionalKzt = fx.toKzt(unitPrice.multiply(verdict.quantity()), Ccy.USD);
        LocalDate today = LocalDate.now(ALMATY);
        Instant dayStart = today.atStartOfDay(ALMATY).toInstant();
        Instant dayEnd = today.plusDays(1).atStartOfDay(ALMATY).toInstant();
        BigDecimal dailyPnlPct = RiskLimitEvaluator.dailyPnlPct(dailyPnl.realizedOn(today), total);
        // D-009: the gain test uses the price the SELL is submitted at (market first), so a model-written entry below
        // the average entry cannot let a gain-taking SELL escape the holding period (AUTO-20261205-14).
        boolean sellRealizesGain = verdict.action() == Action.SELL
                && held != null && refPrice(verdict, ctx).compareTo(held.avgEntryPrice()) > 0;
        return new RiskContext(
                // Every PENDING row is a trade of today once filled (AUTO-20261203-3).
                tradeQuery.countBetween(dayStart, dayEnd) + pending.size(),
                (portfolio == null ? 0 : portfolio.positions().size())
                        + pendingNewPositions(portfolio, symbol, pending),
                held != null,
                held != null ? held.openedAt() : null,
                total,
                held != null ? held.marketValueKzt() : BigDecimal.ZERO,
                orderNotionalKzt,
                dailyPnlPct,
                now,
                sellRealizesGain);
    }

    /**
     * The row of {@code symbol} the live path acts on (AUTO-20261218-25): with the symbol held on several venues, the
     * US/USD row first, then a row whose venue and currency are US/USD or unknown, and only then the first row — so
     * the venue/currency checks and the SELL quantity do not depend on the order of the portfolio rows.
     */
    private static Position findPosition(Portfolio portfolio, String symbol) {
        if (portfolio == null) {
            return null;
        }
        Position first = null;
        Position unknown = null;
        for (Position p : portfolio.positions()) {
            if (!symbol.equals(p.secCode())) {
                continue;
            }
            if (p.venue() == LIVE_VENUE && p.priceCurrency() == LIVE_CCY) {
                return p;
            }
            if (unknown == null && (p.venue() == null || p.venue() == LIVE_VENUE)
                    && (p.priceCurrency() == null || p.priceCurrency() == LIVE_CCY)) {
                unknown = p;
            }
            if (first == null) {
                first = p;
            }
        }
        return unknown != null ? unknown : first;
    }

    /** No verdict is built: log at ERROR and tell the operator, never fall back to HOLD. */
    /**
     * The text an operator sees for a failure: the message when it has one, otherwise the exception's class name,
     * so a message-less exception never reads as "(null)" (AUTO-20261205-4). A database exception shows only its
     * class: its message carries SQL or a connection URL, which stays in the ERROR log (AUTO-20261215-15). This also
     * holds when the database exception is a cause, e.g. wrapped by {@code ContextAssembler} into a
     * {@code SourceFailureException} (AUTO-20261217-17).
     */
    private static String describe(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof DataAccessException) {
                return "database error: " + t.getClass().getSimpleName() + ", details in the log";
            }
        }
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private void fail(String symbol, String reason, Exception e) {
        LOG.error("NO VERDICT for {}: {}", symbol, reason, e);
        Notifier n = notifier.getIfAvailable();
        if (n != null) {
            n.alert(symbol, "NO VERDICT: " + reason);
        }
    }

    private void notify(Verdict verdict, String summary) {
        Notifier n = notifier.getIfAvailable();
        if (n != null) {
            n.send(verdict, summary);
        } else {
            LOG.info("Verdict {} {} - {}", verdict.action(), verdict.symbol(), summary);
        }
    }
}
