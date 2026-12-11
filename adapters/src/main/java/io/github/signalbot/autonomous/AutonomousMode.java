package io.github.signalbot.autonomous;

import io.github.signalbot.application.review.Expectancy;
import io.github.signalbot.config.AlpacaProperties;
import io.github.signalbot.config.AutonomousProperties;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.config.FinnhubProperties;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.config.RiskProperties;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.execution.ExecutionMode;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.review.ExpectancySection;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Autonomous paper-trading mode (D-011). {@code signalbot.autonomous.enabled} is the one switch for the full
 * unattended loop: triggers (T1 price move / T2 news / T3 earnings) → Claude verdict → code-side risk sizing →
 * <b>AUTO</b> fill on the <b>paper</b> wallet → journal in R. The loop itself is the existing pieces (the dispatcher,
 * {@code LiveDecisionHandler}, the {@code ExecutionMode.AUTO} sweeper and the R journal); this class only makes the
 * switch coherent and the posture explicit.
 *
 * <p><b>It never enables real orders.</b> There is no order-placing port, method or adapter (README, CLAUDE.md,
 * {@code NoOrderPortTest}); every fill books only the paper wallet. The broker seam — the one place a future real
 * adapter could attach — is the {@code ExecutionService} fill chokepoint and {@code ExecutionMode}; it stays
 * paper-only and is deliberately not implemented (D-011).
 *
 * <p><b>Fail fast, not half-on.</b> When the switch is on, startup fails unless the three sub-flags agree and the
 * Alpaca market-data feed is enabled, so an operator can never end up with triggers firing while executions sit in
 * MANUAL (nothing fills), Claude disabled (nothing decides) or no prices (nothing triggers, exits or fills) — a
 * half-on state that would silently stop trading for an unattended run. It also fails unless
 * {@code signalbot.portfolio.source} is {@code paper}: fills book the paper wallet, so exits and sizing must read it
 * too (AUTO-20261206-11). And it fails when the D-006 earnings blackout is on but Finnhub, the only earnings
 * calendar, is off: the blackout would otherwise be silently skipped on every BUY (AUTO-20261209-12).
 */
@Component
public class AutonomousMode {

    private static final Logger LOG = LoggerFactory.getLogger(AutonomousMode.class);

    private final AutonomousProperties props;
    private final ClaudeProperties claude;
    private final TriggerProperties trigger;
    private final ExecutionProperties execution;
    private final TradeQueryStore tradeQuery;
    /** {@code null} means "not checked" (the five-argument constructor); Spring always passes it. */
    private final AlpacaProperties alpaca;
    /** {@code null} means "not checked" (the five- and six-argument constructors); Spring always passes it. */
    private final PortfolioProperties portfolio;
    /** {@code null} means "not checked" (the shorter constructors); Spring always passes both. */
    private final RiskProperties risk;
    private final FinnhubProperties finnhub;

    /** Without the Alpaca and portfolio properties: neither the market-data feed nor the source is checked. */
    public AutonomousMode(AutonomousProperties props, ClaudeProperties claude, TriggerProperties trigger,
                          ExecutionProperties execution, TradeQueryStore tradeQuery) {
        this(props, claude, trigger, execution, tradeQuery, null, null);
    }

    /** Without the portfolio properties: the portfolio source is not checked. */
    public AutonomousMode(AutonomousProperties props, ClaudeProperties claude, TriggerProperties trigger,
                          ExecutionProperties execution, TradeQueryStore tradeQuery, AlpacaProperties alpaca) {
        this(props, claude, trigger, execution, tradeQuery, alpaca, null);
    }

    /** Without the risk and Finnhub properties: the earnings calendar is not checked. */
    public AutonomousMode(AutonomousProperties props, ClaudeProperties claude, TriggerProperties trigger,
                          ExecutionProperties execution, TradeQueryStore tradeQuery, AlpacaProperties alpaca,
                          PortfolioProperties portfolio) {
        this(props, claude, trigger, execution, tradeQuery, alpaca, portfolio, null, null);
    }

    @Autowired
    public AutonomousMode(AutonomousProperties props, ClaudeProperties claude, TriggerProperties trigger,
                          ExecutionProperties execution, TradeQueryStore tradeQuery, AlpacaProperties alpaca,
                          PortfolioProperties portfolio, RiskProperties risk, FinnhubProperties finnhub) {
        this.props = props;
        this.claude = claude;
        this.trigger = trigger;
        this.execution = execution;
        this.tradeQuery = tradeQuery;
        this.alpaca = alpaca;
        this.portfolio = portfolio;
        this.risk = risk;
        this.finnhub = finnhub;
    }

    /**
     * Validate the switch and announce the posture at startup. When autonomous mode is on and a sub-flag disagrees,
     * this throws so the context fails to start (fail fast); otherwise it only logs.
     */
    @PostConstruct
    void start() {
        if (!props.enabled()) {
            LOG.info("Autonomous paper trading: OFF — executions wait for manual confirmation (execution.mode={}).",
                    execution.mode());
            return;
        }
        boolean executionAuto = execution.mode() == ExecutionMode.AUTO;
        List<String> violations = new ArrayList<>(alpaca == null
                ? violations(claude.enabled(), trigger.dryRun(), executionAuto)
                : violations(claude.enabled(), trigger.dryRun(), executionAuto, alpaca.enabled()));
        if (portfolio != null) {
            portfolioViolation(portfolio.source()).ifPresent(violations::add);
        }
        if (risk != null && finnhub != null) {
            earningsCalendarViolation(risk.earningsBlackoutTradingDays(), finnhub.enabled())
                    .ifPresent(violations::add);
        }
        if (!violations.isEmpty()) {
            throw new IllegalStateException(
                    "signalbot.autonomous.enabled=true, but the autonomous loop is not fully wired: "
                            + String.join("; ", violations)
                            + ". Set those, or set signalbot.autonomous.enabled=false.");
        }
        LOG.info(banner());
        LOG.info("Autonomous track record at startup:\n{}", trackRecord());
    }

    /** Liveness heartbeat: proves the unattended process is alive and logs the running R track record. */
    @Scheduled(cron = "${signalbot.autonomous.track-record-cron:0 0 */6 * * *}", zone = "Asia/Almaty")
    void heartbeat() {
        if (!props.enabled()) {
            return;
        }
        LOG.info("Autonomous paper loop alive.\n{}", trackRecord());
    }

    private String trackRecord() {
        return ExpectancySection.format(Expectancy.of(tradeQuery.closedResultsR()), tradeQuery.closedWithoutRCount());
    }

    /**
     * What is wrong with the sub-flags when the switch is on, empty when the loop is coherent. Pure, so the rule is
     * one place and testable without a context.
     *
     * @param claudeEnabled {@code claude.enabled} — the decision engine is active
     * @param dryRun        {@code trigger.dry-run} — triggers only log instead of running the live path
     * @param executionAuto {@code execution.mode == AUTO} — fills apply to the paper wallet without confirmation
     */
    static List<String> violations(boolean claudeEnabled, boolean dryRun, boolean executionAuto) {
        List<String> out = new ArrayList<>();
        if (!claudeEnabled) {
            out.add("claude.enabled must be true (nothing decides otherwise)");
        }
        if (dryRun) {
            out.add("trigger.dry-run must be false (triggers only log otherwise)");
        }
        if (!executionAuto) {
            out.add("execution.mode must be AUTO (fills wait for manual confirmation otherwise)");
        }
        return out;
    }

    /**
     * The three checks of {@link #violations(boolean, boolean, boolean)} plus the market-data feed: with
     * {@code alpaca.enabled=false} there is no {@code MarketDataFeed}, {@code PriceHistory} or {@code MarketClock},
     * so no price triggers fire, every BUY is rejected, stops and trailing exits never fire and AUTO fills have no
     * price, while news and earnings triggers still spend Claude calls.
     *
     * @param alpacaEnabled {@code alpaca.enabled} — the market-data feed is wired
     */
    static List<String> violations(boolean claudeEnabled, boolean dryRun, boolean executionAuto,
                                   boolean alpacaEnabled) {
        List<String> out = violations(claudeEnabled, dryRun, executionAuto);
        if (!alpacaEnabled) {
            out.add("alpaca.enabled must be true (no prices: no triggers, no exits, no fills otherwise)");
        }
        return out;
    }

    /**
     * The portfolio source the autonomous loop needs: every AUTO fill books only the paper wallet, while
     * {@code ExitGuardHandler} and {@code LiveDecisionHandler} read the {@code PortfolioReader} chosen by
     * {@code portfolio.source}. With FILE or PRIVATE, a paper position is invisible to the exit guard (no SELL, no
     * stop) and sizing reads another account's cash. Pure, so the rule is one place and testable without a context.
     *
     * @param source {@code signalbot.portfolio.source}; {@code null} (unset) is not checked
     * @return the violation for FILE and PRIVATE, empty for PAPER and {@code null}
     */
    static Optional<String> portfolioViolation(PortfolioSource source) {
        if (source == null || source == PortfolioSource.PAPER) {
            return Optional.empty();
        }
        return Optional.of("portfolio.source must be paper "
                + "(fills book the paper wallet; exits and sizing read the portfolio source)");
    }

    /**
     * The earnings calendar the D-006 blackout needs: {@code FinnhubEarningsCalendar} exists only with
     * {@code finnhub.enabled=true}, and without a calendar {@code LiveDecisionHandler} skips the blackout on every
     * BUY. Setting the blackout to 0 is the explicit opt-out. Pure, so the rule is one place and testable without a
     * context.
     *
     * @param blackoutTradingDays {@code signalbot.risk.earnings-blackout-trading-days}; 0 switches the blackout off
     * @param finnhubEnabled      {@code signalbot.finnhub.enabled} — the earnings calendar is wired
     * @return the violation when the blackout is on and Finnhub is off, empty otherwise
     */
    static Optional<String> earningsCalendarViolation(int blackoutTradingDays, boolean finnhubEnabled) {
        if (blackoutTradingDays <= 0 || finnhubEnabled) {
            return Optional.empty();
        }
        return Optional.of("finnhub.enabled must be true (the earnings blackout of D-006 has no calendar), "
                + "or set signalbot.risk.earnings-blackout-trading-days=0");
    }

    private static String banner() {
        return """
                ========================================================================
                AUTONOMOUS PAPER TRADING: ON
                  loop:    triggers (T1 price / T2 news / T3 earnings) -> Claude verdict
                           -> risk sizing (code) -> AUTO fill on the PAPER wallet
                  journal: every fill books paper_trade; closed trades carry result_r;
                           the nightly review reports expectancy in R
                  REAL BROKER ORDERS: OFF. No order-placing port, method or adapter
                  exists (NoOrderPortTest); every fill touches only the paper wallet.
                ========================================================================""";
    }
}
