package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.ExitGuard;
import io.github.signalbot.application.trigger.ExitSignal;
import io.github.signalbot.application.trigger.ExitType;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.Notifier;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionSource;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.FiredExitStore;
import io.github.signalbot.persistence.PositionGuardStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** D-013 on a real PostgreSQL: a fired stop whose SELL was not submitted goes on after a restart. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"signalbot.trigger.guard-snapshot-ms=3600000", "signalbot.execution.sweep-ms=3600000"})
class FiredExitSurvivesRestartTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ExitSignal STOP = new ExitSignal("KO", ExitType.EXIT_STOP, new BigDecimal("95"),
            new BigDecimal("96"));

    @Autowired
    JdbcClient db;
    @Autowired
    FiredExitStore firedExits;
    @Autowired
    PositionGuardStore guards;
    @Autowired
    ExecutionStore executions;
    @Autowired
    ExecutionService service;
    private final PortfolioReader portfolio = mock(PortfolioReader.class);

    @BeforeEach
    void clean() {
        db.sql("TRUNCATE fired_exits, position_guards, executions RESTART IDENTITY CASCADE").update();
        guards.upsert("KO", new BigDecimal("96"), null);
    }

    /** One process: its guard and handler in memory, started as the application does it. */
    private final class Process {
        final ExitGuard guard = new ExitGuard();
        final ExitGuardHandler handler;

        @SuppressWarnings("unchecked")
        Process(PositionGuardStore guardStore, FiredExitStore store, ExecutionService executionService) {
            handler = new ExitGuardHandler(portfolio, mock(ObjectProvider.class), guard, guardStore, executionService,
                    Clock.systemUTC(), store);
            new FiredExitLoader(firedExits, handler).run(null);
            new GuardLoader(guard, guards, new TrailingStateWriter(guard, guards)).run(null);
        }
    }

    private Process start() {
        return new Process(guards, firedExits, service);
    }

    private void holds(boolean held) {
        Position p = new Position("KO", null, Venue.US, BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("100"),
                new BigDecimal("95"), Ccy.USD, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, false,
                Instant.now());
        org.mockito.Mockito.reset(portfolio);
        when(portfolio.read()).thenReturn(new Portfolio(held ? List.of(p) : List.of(), BigDecimal.ZERO, Map.of(),
                Instant.now()));
    }

    private long stored() {
        return db.sql("SELECT count(*) FROM fired_exits").query(Long.class).single();
    }

    private void assertOneSell() {
        assertThat(executions.findPending()).singleElement().satisfies(row -> {
            assertThat(row.source()).isEqualTo(ExecutionSource.EXIT);
            assertThat(row.symbol()).isEqualTo("KO");
            assertThat(row.quantity()).isEqualByComparingTo("10");
            assertThat(row.refPrice()).isEqualByComparingTo("95");
        });
    }

    @Test
    void aStopWhosePortfolioReadFailedIsSoldAfterARestart() {
        when(portfolio.read()).thenThrow(new SourceFailureException("paper", "no price"));
        start().handler.handle(STOP);
        assertThat(guards.findAllGuards()).isEmpty();
        assertThat(executions.findPending()).isEmpty();
        assertThat(stored()).isEqualTo(1);

        holds(true);
        Process restarted = start();
        assertThat(restarted.guard.armedSymbols()).isEmpty();
        restarted.handler.onTick();
        restarted.handler.onTick();

        assertOneSell();
        assertThat(stored()).isZero();
    }

    @Test
    void aStopWhoseSellCouldNotBeCreatedIsSoldAfterARestart() {
        holds(true);
        ExecutionService down = mock(ExecutionService.class);
        when(down.submit(any(), any(), any())).thenThrow(new DataAccessResourceFailureException("down"));
        assertThatThrownBy(() -> new Process(guards, firedExits, down).handler.handle(STOP))
                .isInstanceOf(DataAccessResourceFailureException.class);

        start().handler.onTick();

        assertOneSell();
        assertThat(stored()).isZero();
    }

    @Test
    void aCrashBetweenTheWriteAndTheDeleteOfTheGuardSellsOnce() {
        holds(true);
        firedExits.save(STOP, Instant.now().plusSeconds(1));

        Process restarted = start();

        assertThat(restarted.guard.armedSymbols()).as("the fired guard is not armed again").isEmpty();
        restarted.handler.onTick();
        assertOneSell();
    }

    @Test
    void aCrashRightAfterTheSellWasSubmittedDoesNotSellTwice() {
        holds(true);
        FiredExitStore cannotDelete = new FiredExitStore(db) {
            @Override
            public void delete(String symbol) {
                throw new DataAccessResourceFailureException("down");
            }
        };
        new Process(guards, cannotDelete, service).handler.handle(STOP);
        assertThat(stored()).isEqualTo(1);

        start().handler.onTick();

        assertOneSell();
        assertThat(stored()).isZero();
    }

    @Test
    void whenTheExitCannotBeWrittenItsGuardStaysAndFiresAgainAfterARestart() {
        when(portfolio.read()).thenThrow(new SourceFailureException("paper", "no price"));
        FiredExitStore down = new FiredExitStore(db) {
            @Override
            public void save(ExitSignal signal, Instant firedAt) {
                throw new DataAccessResourceFailureException("down");
            }
        };
        Process first = new Process(guards, down, service);
        first.handler.handle(STOP);
        first.handler.retryFailedDeletes();

        assertThat(guards.findAllGuards()).hasSize(1);
        assertThat(start().guard.armedSymbols()).containsExactly("KO");
    }

    @Test
    void anOrdinaryExitAndOneWithoutSharesLeaveNothingBehind() {
        holds(true);
        start().handler.handle(STOP);
        assertOneSell();
        assertThat(stored()).isZero();

        holds(false);
        start().handler.handle(new ExitSignal("XOM", ExitType.EXIT_STOP, BigDecimal.ONE, BigDecimal.TEN));
        assertThat(stored()).isZero();
    }

    @Test
    void anAddOnBuyIsRefusedWhileTheFiredStopHasNoSell() {
        long buy = executions.insertPending("KO", Action.BUY,
                ExecutionSource.VERDICT, BigDecimal.ONE, new BigDecimal("85"), null, new BigDecimal("95"),
                Instant.now());
        when(portfolio.read()).thenThrow(new SourceFailureException("paper", "no price"));
        Process process = start();
        process.handler.handle(STOP);

        assertThat(service.fill(buy, new BigDecimal("95")).state())
                .isEqualTo(ExecutionState.FAILED);

        assertThat(guards.findAllGuards()).isEmpty();
        holds(true);
        process.handler.onTick();
        assertOneSell();
    }

    @Test
    void aTickDuringTheAlertWritesTheExitBeforeItDeletesTheGuard() {
        when(portfolio.read()).thenThrow(new SourceFailureException("paper", "no price"));
        boolean[] down = {true};
        FiredExitStore flaky = new FiredExitStore(db) {
            @Override
            public void save(ExitSignal signal, Instant firedAt) {
                if (down[0]) {
                    throw new DataAccessResourceFailureException("down");
                }
                super.save(signal, firedAt);
            }
        };
        ExitGuardHandler[] handler = new ExitGuardHandler[1];
        Notifier notifier = mock(Notifier.class);
        doAnswer(call -> {
            down[0] = false;
            handler[0].onTick();
            return null;
        }).when(notifier).send(any(), any());
        @SuppressWarnings("unchecked")
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notifier);
        handler[0] = new ExitGuardHandler(portfolio, provider, new ExitGuard(), guards, service, Clock.systemUTC(),
                flaky);

        handler[0].handle(STOP);

        assertThat(guards.findAllGuards()).isEmpty();
        assertThat(stored()).isEqualTo(1);
    }

    @Test
    void aGuardThatCouldNotBeDeletedDoesNotFireASecondSellAfterARestart() {
        holds(true);
        boolean[] down = {true};
        PositionGuardStore cannotDelete = new PositionGuardStore(db) {
            @Override
            public void delete(String symbol) {
                if (down[0]) {
                    throw new DataAccessResourceFailureException("down");
                }
                super.delete(symbol);
            }
        };
        Process first = new Process(cannotDelete, firedExits, service);
        first.handler.handle(STOP);
        assertOneSell();

        assertThat(start().guard.armedSymbols()).isEmpty();
        assertThat(stored()).isZero();

        guards.upsert("KO", new BigDecimal("96"), null);
        down[0] = false;
        first.handler.onTick();
        assertThat(guards.findAllGuards()).isEmpty();
    }

    @Test
    void aRowThatCouldNotBeRemovedIsRemovedOnTheNextTick() {
        holds(true);
        boolean[] down = {true};
        FiredExitStore flaky = new FiredExitStore(db) {
            @Override
            public void delete(String symbol) {
                if (down[0]) {
                    throw new DataAccessResourceFailureException("down");
                }
                super.delete(symbol);
            }
        };
        Process process = new Process(guards, flaky, service);
        process.handler.handle(STOP);
        assertThat(firedExits.waiting("KO")).isTrue();

        down[0] = false;
        process.handler.onTick();

        assertThat(firedExits.waiting("KO")).isFalse();
        assertOneSell();
    }

    @Test
    void droppingAnOldExitKeepsTheRowOfANewerOne() {
        when(portfolio.read()).thenThrow(new SourceFailureException("paper", "no price"));
        ExitGuard guard = new ExitGuard();
        ExitSignal newer = new ExitSignal("KO", ExitType.EXIT_STOP, new BigDecimal("84"), new BigDecimal("85"));
        ExitGuardHandler[] handler = new ExitGuardHandler[1];
        ExecutionService down = mock(ExecutionService.class);
        when(down.submit(any(), any(), any())).thenThrow(new DataAccessResourceFailureException("down"));
        Notifier notifier = mock(Notifier.class);
        doAnswer(call -> {
            if (call.getArgument(1, String.class).contains("is dropped")) {
                assertThatThrownBy(() -> handler[0].handle(newer))
                        .isInstanceOf(DataAccessResourceFailureException.class);
            }
            return null;
        }).when(notifier).alert(any(), any());
        @SuppressWarnings("unchecked")
        ObjectProvider<Notifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(notifier);
        handler[0] = new ExitGuardHandler(portfolio, provider, guard, guards, down, Clock.systemUTC(), firedExits);
        handler[0].handle(STOP);

        holds(true);
        guard.arm("KO", new BigDecimal("85"), null);
        handler[0].retryUnsubmitted();

        assertThat(firedExits.restore()).singleElement()
                .satisfies(e -> assertThat(e.triggerPrice()).isEqualByComparingTo("84"));
    }
}
