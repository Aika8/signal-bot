package io.github.signalbot.decision;

import io.github.signalbot.config.ClaudeBudgetProperties;
import io.github.signalbot.config.ClaudeProperties;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.ClaudeCallStore;
import io.github.signalbot.persistence.ClaudeCallStore.DryRunTotals;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * D-014 against a real PostgreSQL (needs Docker; CI fails on a skip). Prices here make one call's worst case exactly
 * 0.10 USD: 1,000 overhead tokens at 0.50 and 4,000 output tokens at 24.875 per million.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
class ClaudeBudgetIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /** 10:00 in New York. */
    private static final Instant MORNING = Instant.parse("2026-12-30T15:00:00Z");
    private static final String MODEL = "test-model";
    private static final ClaudeBudgetProperties.Price PRICE = new ClaudeBudgetProperties.Price(
            usd("0.50"), usd("24.875"), usd("0.50"), usd("0.05"));

    @Autowired
    ClaudeCallStore store;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    JdbcClient db;

    private final List<String> alerts = new ArrayList<>();
    private boolean telegramWorks = true;
    private Instant now = MORNING;

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    private static BigDecimal usd(String v) {
        return new BigDecimal(v);
    }

    @BeforeEach
    void clean() {
        db.sql("DELETE FROM claude_calls").update();
        db.sql("DELETE FROM claude_budgets").update();
    }

    private ClaudeBudget budget() {
        return budget("1.00", "0.30");
    }

    /** A new instance over the same database: what a restart leaves. */
    private ClaudeBudget budget(String cap, String reserve) {
        return budget(cap, reserve, store);
    }

    @SuppressWarnings("unchecked")
    private ClaudeBudget budget(String cap, String reserve, ClaudeCallStore calls) {
        Notifier notifier = mock(Notifier.class);
        when(notifier.deliver(any(), any())).thenAnswer(call -> {
            if (telegramWorks) {
                alerts.add(call.getArgument(1));
            }
            return telegramWorks;
        });
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notifier);
        return new ClaudeBudget(calls, new ClaudeBudgetProperties(usd(cap), usd("0.25"), usd(reserve), usd("3"), 1200,
                Map.of(MODEL, PRICE)), new ClaudeProperties(true, MODEL, 4000),
                new ClaudeBudgetAlerts(calls, provider), transactions, clock);
    }

    private static ClaudeRequest verdict(boolean held) {
        return new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, "AAPL", held, "", "", null);
    }

    private BigDecimal counted() {
        return store.totalsBetween("SIGNALS", Instant.EPOCH, now.plusSeconds(1)).usd();
    }

    private static void assertUsd(String expected, BigDecimal actual) {
        assertEquals(0, usd(expected).compareTo(actual), "expected " + expected + " USD but was " + actual);
    }

    private static ClaudeBudgetExceededException refused(ClaudeBudget budget, ClaudeRequest request) {
        return assertThrows(ClaudeBudgetExceededException.class, () -> budget.reserve(request));
    }

    @Test
    void parallelCallersNeverPassTheCap() throws Exception {
        // Two service instances, as if a second process ran by mistake: the lock is in the database.
        List<ClaudeBudget> budgets = List.of(budget(), budget());
        int callers = 32;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        List<Future<Boolean>> results = new ArrayList<>();
        try {
            for (int i = 0; i < callers; i++) {
                ClaudeBudget budget = budgets.get(i % 2);
                Callable<Boolean> caller = () -> {
                    start.await();
                    try {
                        budget.reserve(verdict(true));
                        return true;
                    } catch (ClaudeBudgetExceededException e) {
                        return false;
                    }
                };
                results.add(pool.submit(caller));
            }
            start.countDown();
            int reserved = 0;
            for (Future<Boolean> result : results) {
                reserved += result.get() ? 1 : 0;
            }
            assertEquals(10, reserved, "ten worst cases of 0.10 USD fit one dollar, no more and no fewer");
        } finally {
            pool.shutdownNow();
        }
        assertUsd("1.00", counted());
    }

    @Test
    void aReservationLeftByACrashStillCountsAfterARestart() {
        ClaudeBudget before = budget();
        for (int i = 0; i < 10; i++) {
            before.reserve(verdict(true));
        }
        now = now.plus(Duration.ofHours(1));

        assertTrue(refused(budget(), verdict(true)).closed());
        assertUsd("1.00", counted());
    }

    @Test
    void settledCallsCountTheirRealCostSoMoreCallsFit() {
        ClaudeBudget budget = budget();
        for (int i = 0; i < 30; i++) {
            budget.settle(budget.reserve(verdict(true)), new TokenUsage(250, 1000, 0, 0));
        }
        assertUsd("0.75", counted());
    }

    @Test
    void anUnknownOutcomeKeepsTheReservationAndAReleaseGivesItBack() {
        ClaudeBudget budget = budget();
        budget.unknown(budget.reserve(verdict(true)));
        assertUsd("0.10", counted());
        budget.release(budget.reserve(verdict(true)));
        assertUsd("0.10", counted());
        assertEquals(List.of("UNKNOWN", "RELEASED"),
                db.sql("SELECT status FROM claude_calls ORDER BY id").query(String.class).list());
    }

    @Test
    void aSymbolNotHeldStopsAtTheCapMinusTheReserveAndAHeldOneGoesOn() {
        ClaudeBudget budget = budget();
        for (int i = 0; i < 7; i++) {
            budget.unknown(budget.reserve(verdict(false)));
        }
        assertTrue(refused(budget, verdict(false)).closed());
        assertTrue(refused(budget, ClaudeRequest.review("", "")).closed(), "the review has no reserve either");
        for (int i = 0; i < 3; i++) {
            budget.unknown(budget.reserve(verdict(true)));
        }
        assertTrue(refused(budget, verdict(true)).closed());
        assertTrue(refused(budget, verdict(false)).closed());

        assertEquals(2, alerts.size(), "one for the part of symbols not held, one for the whole cap: " + alerts);
        assertTrue(alerts.get(0).contains("$0.70 a day") && alerts.get(0).contains("$0.70 of $1.00 spent"),
                alerts.get(0));
        assertTrue(alerts.get(1).contains("$1.00 of $1.00")
                && alerts.get(1).contains("until the next New York day")
                && alerts.get(1).contains("Stops and trailing exits keep working"), alerts.get(1));
    }

    @Test
    void theOperatorIsToldOnceEvenAfterARestart() {
        ClaudeBudget budget = budget();
        for (int i = 0; i < 10; i++) {
            budget.unknown(budget.reserve(verdict(true)));
        }
        refused(budget, verdict(true));
        refused(budget, verdict(true));
        refused(budget(), verdict(true));
        assertEquals(1, alerts.size());
    }

    @Test
    void aFailedAlertIsSentOnTheNextRefusal() {
        ClaudeBudget budget = budget();
        for (int i = 0; i < 10; i++) {
            budget.unknown(budget.reserve(verdict(true)));
        }
        telegramWorks = false;
        refused(budget, verdict(true));
        assertTrue(alerts.isEmpty());
        telegramWorks = true;
        refused(budget, verdict(true));
        refused(budget, verdict(true));
        assertEquals(1, alerts.size());
    }

    @Test
    void aClosedBudgetStaysClosedForASmallerCallUntilTheCapIsRaised() {
        ClaudeBudget budget = budget();
        for (int i = 0; i < 9; i++) {
            budget.unknown(budget.reserve(verdict(true)));
        }
        ClaudeRequest big = new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, "AAPL", true, "",
                "", 8000L);
        ClaudeRequest small = new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, "AAPL", true, "",
                "", 100L);
        assertTrue(refused(budget, big).closed());
        assertTrue(refused(budget, small).closed(), "the operator was told that calls stop");

        budget("2.00", "0.30").reserve(small);
        assertEquals(1, alerts.size());
    }

    @Test
    void callsInFlightRefuseButDoNotCloseTheDay() {
        ClaudeBudget budget = budget();
        List<Long> inFlight = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            inFlight.add(budget.reserve(verdict(true)));
        }
        assertFalse(refused(budget, verdict(true)).closed());
        assertTrue(alerts.isEmpty());

        inFlight.forEach(id -> budget.settle(id, new TokenUsage(0, 1000, 0, 0)));
        budget.reserve(verdict(true));
    }

    @Test
    void theBudgetDayIsTheNewYorkDate() {
        now = Instant.parse("2026-12-31T04:59:59Z"); // 23:59:59 on the 30th in New York
        ClaudeBudget budget = budget();
        for (int i = 0; i < 10; i++) {
            budget.unknown(budget.reserve(verdict(true)));
        }
        refused(budget, verdict(true));
        now = now.plusSeconds(1);
        budget.reserve(verdict(true));

        assertEquals(List.of("2026-12-30", "2026-12-31"), db.sql(
                "SELECT DISTINCT budget_key FROM claude_calls ORDER BY budget_key").query(String.class).list());
    }

    @Test
    void aScanHasItsOwnCapPerKeyAndLeavesSignalsAlone() {
        ClaudeBudget budget = budget();
        ClaudeRequest scan = ClaudeRequest.scan("2026-W53", "MU", "", "", 4000);
        budget.unknown(budget.reserve(scan));
        budget.unknown(budget.reserve(scan));
        assertTrue(refused(budget, scan).closed(), "0.25 USD per scan in this test");
        assertTrue(alerts.get(0).contains("scan 2026-W53"), alerts.get(0));

        budget.reserve(ClaudeRequest.scan("2027-W01", "MU", "", "", 4000));
        budget.reserve(verdict(false));
        assertUsd("0.10", counted());
    }

    @Test
    void theWorstCaseCountsPromptBytesNotCharacters() {
        ClaudeBudget budget = budget();
        // 50,000 two-byte characters: at most 100,000 tokens, at 0.50 USD per million.
        budget.reserve(new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, "AAPL", true,
                "\u0436".repeat(50_000), "", null));
        assertUsd("0.15", counted());
    }

    @Test
    void anUnreadableBudgetMeansNoCall() {
        ClaudeCallStore broken = mock(ClaudeCallStore.class);
        when(broken.spent(any(), any(), any())).thenThrow(new DataAccessResourceFailureException("jdbc:secret"));
        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> budget("1.00", "0.30", broken).reserve(verdict(true)));
        assertFalse(e.getMessage().contains("secret"), e.getMessage());
        assertTrue(e.getMessage().contains("Claude was not called"), e.getMessage());
    }

    @Test
    void anEnabledModelWithoutAPriceRefusesToStart() {
        ClaudeBudgetProperties noPrice = new ClaudeBudgetProperties(usd("1"), usd("1"), usd("0.3"), usd("3"), 1200,
                Map.of());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new ClaudeBudget(store, noPrice,
                new ClaudeProperties(true, MODEL, 4000), null, transactions, clock));
        assertTrue(e.getMessage().contains(MODEL), e.getMessage());
        new ClaudeBudget(store, noPrice, new ClaudeProperties(false, MODEL, 4000), null, transactions, clock);
    }

    @Test
    void dryRunRowsAreEstimatedCountedAndNeverSpent() {
        ClaudeBudget budget = budget();
        ClaudeRequest prompt = new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, "AAPL", false,
                "s".repeat(200), "u".repeat(101), null);
        budget.recordDryRun("AAPL", prompt);
        budget.recordDryRun("MSFT", null);

        Map<String, Object> row = db.sql("SELECT * FROM claude_calls WHERE symbol = 'AAPL'").query().singleRow();
        assertEquals("DRY_RUN", row.get("status"));
        assertEquals(101L, row.get("input_tokens"), "301 characters at 3 per token");
        assertEquals(1200L, row.get("output_tokens"));
        assertEquals(false, row.get("cap_would_stop"));
        assertUsd("0.029901", (BigDecimal) row.get("estimated_usd"));

        ClaudeSpend spend = new ClaudeSpend(store);
        Instant to = now.plusSeconds(1);
        DryRunTotals dry = spend.dryRunBetween(ClaudeBucket.SIGNALS, MORNING, to);
        assertEquals(2, dry.calls());
        assertEquals(1, dry.withoutEstimate());
        assertUsd("0.029901", dry.estimatedUsd());
        assertEquals(0, spend.between(ClaudeBucket.SIGNALS, MORNING, to).calls());
        assertEquals("Claude calls: 0, cost 0.00 USD; dry run: 2 would-be calls, about 0.03 USD "
                + "(1 without an estimate), 0 over the cap", spend.line(MORNING, to));

        budget.unknown(budget.reserve(verdict(true)));
        assertUsd("0.10", counted());
    }

    @Test
    void aDryRunSaysWhenTheCapWouldHaveStopped() {
        ClaudeBudget budget = budget();
        for (int i = 0; i < 25; i++) {
            budget.recordDryRun("AAPL", verdict(false));
        }
        // 0.02985 USD each; a call is let through while spent + 0.10 <= 0.70, so 21 of them.
        DryRunTotals dry = store.dryRunBetween("SIGNALS", MORNING, now.plusSeconds(1));
        assertEquals(25, dry.calls());
        assertEquals(4, dry.capWouldStop());
        assertTrue(alerts.isEmpty(), "a dry run tells nobody that Claude stopped");
    }

    @Test
    void releasedCallsAreNotInTheSpendReport() {
        ClaudeBudget budget = budget();
        budget.release(budget.reserve(verdict(true)));
        budget.settle(budget.reserve(verdict(true)), new TokenUsage(0, 1000, 0, 0));
        budget.unknown(budget.reserve(ClaudeRequest.scan("s", null, "", "", 4000)));
        assertEquals("Claude calls: 2, cost 0.12 USD",
                new ClaudeSpend(store).line(MORNING, now.plusSeconds(1)));
        assertEquals("Claude calls: 0, cost 0.00 USD",
                new ClaudeSpend(store).line(now.plusSeconds(1), now.plusSeconds(2)));
    }
}
