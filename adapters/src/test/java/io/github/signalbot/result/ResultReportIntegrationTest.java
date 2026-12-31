package io.github.signalbot.result;

import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.config.PortfolioSource;
import io.github.signalbot.config.TriggerProperties;
import io.github.signalbot.decision.ClaudeSpend;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.ClaudeCallStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ResultStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** D-019 on a real PostgreSQL: the start is stored once, and the section adds up. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class ResultReportIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant START = Instant.parse("2027-01-04T10:00:00Z");
    private static final LocalDate SESSION = LocalDate.parse("2026-12-31");

    @Autowired
    JdbcClient db;
    @Autowired
    ResultStore store;
    @Autowired
    ExecutionStore executions;
    @Autowired
    ClaudeSpend claudeSpend;
    @Autowired
    ClaudeCallStore calls;

    private final PortfolioReader wallet = mock(PortfolioReader.class);
    private final FxConverter fx = mock(FxConverter.class);
    private final SpyBars spy = mock(SpyBars.class);

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @SuppressWarnings("unchecked")
    private ResultReport report(Instant now, boolean dryRun, PortfolioSource source) {
        ObjectProvider<SpyBars> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(spy);
        return new ResultReport(store, wallet, fx, executions, claudeSpend, provider,
                new TriggerProperties(dryRun, bd("0.03"), 15, 30, 2, "-", "-"),
                new ClaudeProperties(true, "m", 4000), new PortfolioProperties(source, null),
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private void walletIs(String kzt, String rate) {
        Portfolio portfolio = mock(Portfolio.class);
        when(portfolio.totalValueKzt()).thenReturn(bd(kzt));
        when(wallet.read()).thenReturn(portfolio);
        when(fx.rateOf(Ccy.USD)).thenReturn(bd(rate));
    }

    @BeforeEach
    void clean() {
        db.sql("TRUNCATE result_baseline, tax_ledger, claude_calls, executions, paper_trade, scan_pick, watchlist, "
                + "scan_candidate, scan_run RESTART IDENTITY CASCADE").update();
        when(spy.lastClose(LocalDate.parse("2027-01-04"))).thenReturn(new SpyBars.Close(SESSION, bd("690.5")));
        walletIs("1600000", "456.73");
    }

    @Test
    void theStartIsStoredOnceAndADryRunDoesNotStartIt() {
        report(START, true, PortfolioSource.PAPER).startOnce();
        assertThat(store.baseline()).isEmpty();
        assertThat(report(START, true, PortfolioSource.PAPER).section()).contains("not started");

        report(START, false, PortfolioSource.PAPER).startOnce();
        walletIs("9", "9");
        report(START.plusSeconds(3600), false, PortfolioSource.PAPER).startOnce();

        ResultStore.Baseline b = store.baseline().orElseThrow();
        assertThat(b.startedAt()).isEqualTo(START);
        assertThat(b.session()).isEqualTo(SESSION);
        assertThat(b.equityKzt()).isEqualByComparingTo("1600000");
        assertThat(b.spyClose()).isEqualByComparingTo("690.5");
        assertThat(b.usdKzt()).isEqualByComparingTo("456.73");
    }

    @Test
    void aFailedSourceStoresNoHalfStart() {
        when(wallet.read()).thenThrow(new SourceFailureException("paper", "no price"));

        report(START, false, PortfolioSource.PAPER).startOnce();

        assertThat(store.baseline()).isEmpty();
    }

    @Test
    void theSectionCountsTaxAndEveryClaudeCallIncludingThoseBeforeTheStart() {
        report(START, false, PortfolioSource.PAPER).startOnce();
        long scanCall = calls.insertReserved(new ClaudeCallStore.Call("SCAN", "scan-1", "SCAN", null, "m"), bd("0.5"),
                START.minusSeconds(86_400));
        calls.settle(scanCall, bd("0.30"), 1, 1, 0, 0, START.minusSeconds(86_000));
        calls.insertReserved(new ClaudeCallStore.Call("SIGNALS", "2027-01-05", "VERDICT", "KO", "m"), bd("0.70"),
                START.plusSeconds(60));
        db.sql("""
                INSERT INTO paper_trade (sec_code, action, quantity, fill_price, notional, currency, filled_at)
                VALUES ('KO', 'SELL', 1, 70, 32000, 'USD', now())
                """).update();
        db.sql("INSERT INTO tax_ledger (trade_id, realized_gain, tax_amount, accrued_at) "
                + "VALUES (1, 10000, 1000, :at)").param("at", java.sql.Timestamp.from(START.plusSeconds(90))).update();
        walletIs("1616000", "460");
        when(spy.growthSince(SESSION)).thenReturn(bd("1.02"));

        String section = report(START.plusSeconds(86_400), false, PortfolioSource.PAPER).section();

        // 16000 - 1000 tax - 1.00 USD x 460 = 14540 KZT = 0.91 %
        assertThat(section).contains("since the close of 2026-12-31")
                .contains("Bot: +14540.00 KZT (+0.91 %); paid: fees 0.00, tax 1000.00, Claude 460.00 KZT (1.00 USD)")
                // 1600000 x 1.02 x 460 / 456.73 - 1600000
                .contains("SPY with dividends, same money: +43684.45 KZT (+2.73 %); in USD +2.00 %, "
                        + "rate 456.73 -> 460.00")
                .contains("Bot is 1.82 points behind SPY");
    }

    @Test
    void withoutASpyPriceThereIsNoNumberAndAnotherSourceHasNoResult() {
        report(START, false, PortfolioSource.PAPER).startOnce();
        when(spy.growthSince(SESSION)).thenThrow(new SourceFailureException("alpaca", "no SPY bars"));

        assertThat(report(START, false, PortfolioSource.PAPER).section())
                .startsWith("Result after fees, tax and Claude: not available (").contains("no SPY bars")
                .doesNotContain("KZT");
        assertThat(report(START, false, PortfolioSource.FILE).section()).contains("only for the paper wallet");
    }

    @Test
    void theGroupsOfAnOlderScanAreComparedWithSpySinceThatScan() {
        scan(1, "2026-12-31", "100");
        candidate(1, "KO", "50");
        candidate(1, "XOM", "100");
        candidate(1, "GONE", "10");
        pick(1, "KO", "PROPOSED");
        pick(1, "XOM", "REJECTED");
        pick(1, "GONE", "REJECTED");
        pick(1, "XOM", "CONTROL");
        assertThat(store.groupScores()).isEmpty();

        scan(2, "2027-01-08", "102");
        candidate(2, "KO", "55");
        candidate(2, "XOM", "101");
        pick(2, "KO", "CONTROL");

        assertThat(store.groupScores()).containsExactly(
                new ResultStore.GroupScore("PROPOSED", 1, 0, bd("8.00")),
                new ResultStore.GroupScore("REJECTED", 1, 1, bd("-1.00")),
                new ResultStore.GroupScore("CONTROL", 1, 0, bd("-1.00")));
        assertThat(report(START, false, PortfolioSource.PAPER).section()).contains(
                "against SPY since they were listed: proposed +8.00 points (1), "
                        + "rejected -1.00 points (1, 1 without a price), random -1.00 points (1)");
    }

    private void scan(long id, String session, String spyClose) {
        db.sql("INSERT INTO scan_run (id, run_key, started_by, status, started_at, thresholds, session_date, spy_close) "
                + "VALUES (:id, :key, 'CRON', 'DONE', now(), '{}', CAST(:session AS date), :spy)").param("id", id)
                .param("key", "k" + id).param("session", session).param("spy", bd(spyClose)).update();
    }

    private void candidate(long run, String symbol, String close) {
        db.sql("INSERT INTO scan_candidate (run_id, symbol, company, close, stage, reason, shortlisted) "
                + "VALUES (:run, :symbol, 'c', :close, 'SHORTLISTED', '', true)").param("run", run)
                .param("symbol", symbol).param("close", bd(close)).update();
    }

    private void pick(long run, String symbol, String role) {
        db.sql("INSERT INTO scan_pick (run_id, symbol, role, company, sector, reason, created_at) "
                + "VALUES (:run, :symbol, :role, 'c', 's', 'r', now())").param("run", run).param("symbol", symbol)
                .param("role", role).update();
    }
}
