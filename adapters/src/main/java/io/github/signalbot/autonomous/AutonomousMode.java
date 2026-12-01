package io.github.signalbot.autonomous;

import io.github.signalbot.application.review.Expectancy;
import io.github.signalbot.config.AutonomousProperties;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.config.ExecutionProperties;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.execution.ExecutionMode;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.review.ExpectancySection;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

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
 * <p><b>Fail fast, not half-on.</b> When the switch is on, startup fails unless the three sub-flags agree, so an
 * operator can never end up with triggers firing while executions sit in MANUAL (nothing fills) or Claude disabled
 * (nothing decides) — a half-on state that would silently stop trading for an unattended run.
 */
@Component
public class AutonomousMode {

    private static final Logger LOG = LoggerFactory.getLogger(AutonomousMode.class);

    private final AutonomousProperties props;
    private final ClaudeProperties claude;
    private final TriggerProperties trigger;
    private final ExecutionProperties execution;
    private final TradeQueryStore tradeQuery;

    public AutonomousMode(AutonomousProperties props, ClaudeProperties claude, TriggerProperties trigger,
                          ExecutionProperties execution, TradeQueryStore tradeQuery) {
        this.props = props;
        this.claude = claude;
        this.trigger = trigger;
        this.execution = execution;
        this.tradeQuery = tradeQuery;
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
        List<String> violations = violations(claude.enabled(), trigger.dryRun(), execution.mode() == ExecutionMode.AUTO);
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
