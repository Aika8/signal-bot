package io.github.signalbot.result;

import io.github.signalbot.application.result.NetResult;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.decision.ClaudeBucket;
import io.github.signalbot.decision.ClaudeSpend;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.market.AlpacaBarsQuery;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ResultStore;
import io.github.signalbot.persistence.ResultStore.Baseline;
import io.github.signalbot.persistence.ResultStore.GroupScore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * The result after fees, tax and Claude next to SPY with dividends for the same period (D-019): the section of the
 * daily and weekly reviews and the answer to {@code /result}. Computed by code; a part that cannot be read makes the
 * section say so instead of showing a number without it (D-001).
 *
 * <p>The comparison starts once, at the first live run (Claude on, dry run off, paper wallet): {@link #startOnce()}
 * stores the wallet's value, SPY's last close and the dollar rate, and tries again every 10 minutes until it can.
 */
@Service
public class ResultReport {

    static final String TITLE = "Result after fees, tax and Claude";
    private static final Logger LOG = LoggerFactory.getLogger(ResultReport.class);

    private final ResultStore store;
    private final PortfolioReader portfolio;
    private final FxConverter fx;
    private final ExecutionStore executions;
    private final ClaudeSpend claudeSpend;
    private final ObjectProvider<SpyBars> spy;
    private final TriggerProperties trigger;
    private final ClaudeProperties claude;
    private final PortfolioSource source;
    private final Clock clock;
    private volatile boolean started;

    public ResultReport(ResultStore store, PortfolioReader portfolio, FxConverter fx, ExecutionStore executions,
                        ClaudeSpend claudeSpend, ObjectProvider<SpyBars> spy, TriggerProperties trigger,
                        ClaudeProperties claude, PortfolioProperties portfolioProperties, Clock clock) {
        this.store = store;
        this.portfolio = portfolio;
        this.fx = fx;
        this.executions = executions;
        this.claudeSpend = claudeSpend;
        this.spy = spy;
        this.trigger = trigger;
        this.claude = claude;
        this.source = portfolioProperties.source();
        this.clock = clock;
    }

    /** Stores the start of the comparison at the first live run; does nothing afterwards. */
    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "PT10M")
    public void startOnce() {
        if (started || trigger.dryRun() || !claude.enabled() || source != PortfolioSource.PAPER) {
            return;
        }
        SpyBars bars = spy.getIfAvailable();
        if (bars == null) {
            return;
        }
        try {
            if (store.baseline().isEmpty()) {
                if (store.anyTrade()) {
                    LOG.warn("The paper wallet has trades from before the comparison with SPY; it starts now.");
                }
                Instant now = clock.instant();
                SpyBars.Close close = bars.lastClose(LocalDate.ofInstant(now, AlpacaBarsQuery.NEW_YORK));
                Baseline baseline = new Baseline(now, close.session(), portfolio.read().totalValueKzt(),
                        close.price(), fx.rateOf(Ccy.USD));
                store.start(baseline);
                LOG.info("Comparison with SPY starts: {}", baseline);
            }
            started = true;
        } catch (RuntimeException e) {
            LOG.warn("The start of the comparison with SPY could not be stored; trying again in 10 minutes: {}",
                    e.toString());
        }
    }

    /** Reads the wallet itself; for {@code /result} and the weekly review. */
    public String section() {
        return section(null);
    }

    /** @param read the wallet the caller has read already, or {@code null} to read it here; never throws */
    public String section(Portfolio read) {
        try {
            return result(read) + groups();
        } catch (RuntimeException e) {
            LOG.warn("The result section could not be built", e);
            return TITLE + ": not available (" + (e instanceof SourceFailureException ? e.getMessage()
                    : e.getClass().getSimpleName()) + ")\n";
        }
    }

    private String result(Portfolio read) {
        if (source != PortfolioSource.PAPER) {
            return TITLE + ": only for the paper wallet, the source is " + source + "\n";
        }
        Baseline b = store.baseline().orElse(null);
        if (b == null) {
            return TITLE + ": not started; it starts with the first live run (Claude and Alpaca on, dry run off)\n";
        }
        SpyBars bars = spy.getIfAvailable();
        if (bars == null) {
            return TITLE + ": not available (Alpaca is off, so there is no SPY price)\n";
        }
        Instant now = clock.instant();
        BigDecimal claudeUsd = BigDecimal.ZERO;
        for (ClaudeBucket bucket : ClaudeBucket.values()) {
            // from the very first call: choosing the first list was paid for before the start
            claudeUsd = claudeUsd.add(claudeSpend.between(bucket, Instant.EPOCH, now.plusSeconds(1)).usd());
        }
        Portfolio wallet = read != null ? read : portfolio.read();
        return format(b, new NetResult(b.equityKzt(), wallet.totalValueKzt(),
                executions.feeTotalsBetween(b.startedAt(), now.plusSeconds(1)).total(), store.taxSince(b.startedAt()),
                claudeUsd, b.usdKzt(), fx.rateOf(Ccy.USD), bars.growthSince(b.session())));
    }

    static String format(Baseline b, NetResult r) {
        return TITLE + ", since the close of " + b.session() + "\n"
                + "Bot: " + signed(r.netKzt()) + " KZT (" + signed(r.netPct()) + " %); "
                + "paid: fees " + money(r.feesKzt()) + ", tax " + money(r.taxKzt()) + ", Claude "
                + money(r.claudeKzt()) + " KZT (" + money(r.claudeUsd()) + " USD)\n"
                + "SPY with dividends, same money: " + signed(r.spyKzt()) + " KZT (" + signed(r.spyPct()) + " %); "
                + "in USD " + signed(r.spyUsdPct()) + " %, rate " + money(b.usdKzt()) + " -> " + money(r.nowUsdKzt())
                + "\n"
                + (r.aheadPct().signum() == 0 ? "Level with SPY\n" : "Bot is " + r.aheadPct().abs().toPlainString()
                        + " points " + (r.aheadPct().signum() > 0 ? "ahead of" : "behind") + " SPY\n");
    }

    /** Whether choosing helped: the three groups of the scans against SPY; empty until a second scan is there. */
    private String groups() {
        List<GroupScore> scores = store.groupScores();
        if (scores.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("Stocks of the scans against SPY since they were listed:");
        String separator = " ";
        for (GroupScore g : scores) {
            sb.append(separator).append(switch (g.role()) {
                case "PROPOSED" -> "proposed";
                case "REJECTED" -> "rejected";
                default -> "random";
            }).append(' ').append(g.againstSpy() == null ? "no price" : signed(g.againstSpy()) + " points")
                    .append(" (").append(g.counted()).append(g.missing() == 0 ? "" : ", " + g.missing() + " without a price")
                    .append(')');
            separator = ", ";
        }
        return sb.append('\n').toString();
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String signed(BigDecimal value) {
        String text = money(value);
        return value.setScale(2, RoundingMode.HALF_UP).signum() > 0 ? "+" + text : text;
    }
}
