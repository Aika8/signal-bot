package io.github.signalbot.review;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.execution.ExecutionState;
import io.github.signalbot.persistence.DailyPnlStore;
import io.github.signalbot.persistence.DailyReviewStore;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.TradeQueryStore;
import io.github.signalbot.telegram.SignalBotTelegramBot;
import io.github.signalbot.telegram.TelegramSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AUTO-20261216-2: a database exception's message (SQL, a connection URL) never reaches the operator's review
 * message; only its class does, and the full message stays in the log.
 */
class ReviewFailureReasonTest {

    private static final String CHAT = "42";
    private static final String SQL = "select * from trade_journal where secret_column = 1";
    private static final String URL = "jdbc:postgresql://db.internal:5432/signalbot?user=bot";

    private final TradeQueryStore trades = mock(TradeQueryStore.class);
    private final ExecutionStore executions = mock(ExecutionStore.class);
    private final DailyReviewStore reviews = mock(DailyReviewStore.class);
    private final PositionGuardStore guards = mock(PositionGuardStore.class);
    private final DailyPnlStore pnl = mock(DailyPnlStore.class);
    private final TelegramSender sender = mock(TelegramSender.class);
    private final SignalBotTelegramBot bot = mock(SignalBotTelegramBot.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ClaudeReviewer> reviewerProvider = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SignalBotTelegramBot> botProvider = mock(ObjectProvider.class);

    private final Logger nightlyLogger = (Logger) LoggerFactory.getLogger(NightlyReviewJob.class);
    private final Logger weeklyLogger = (Logger) LoggerFactory.getLogger(WeeklyReviewJob.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void setUp() {
        when(pnl.realizedOn(any())).thenReturn(BigDecimal.ZERO);
        when(executions.latenciesBetween(any(), any())).thenReturn(List.of());
        when(executions.slippageBetween(any(), any())).thenReturn(List.of());
        when(executions.countInStateBetween(any(ExecutionState.class), any(), any())).thenReturn(0);
        when(executions.feeTotalsBetween(any(), any())).thenReturn(new ExecutionStore.FeeTotals(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        when(trades.summariesBetween(any(), any())).thenReturn(List.of());
        when(trades.closedResultsR()).thenReturn(List.of());
        when(trades.closedWithoutRCount()).thenReturn(0L);
        when(guards.findAllGuards()).thenReturn(List.of());
        when(botProvider.getIfAvailable()).thenReturn(bot);
        when(reviewerProvider.getIfAvailable()).thenReturn(null);
        logs.start();
        nightlyLogger.addAppender(logs);
        weeklyLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        nightlyLogger.detachAppender(logs);
        weeklyLogger.detachAppender(logs);
    }

    private NightlyReviewJob nightly() {
        PortfolioReader empty = () -> new Portfolio(List.of(), new BigDecimal("1000000"), Map.of(), Instant.EPOCH);
        return new NightlyReviewJob(empty, pnl, trades, executions, reviews, reviewerProvider, botProvider,
                sender, new TelegramProperties(true, "token", "bot", CHAT), new ObjectMapper(), guards);
    }

    private WeeklyReviewJob weekly() {
        return new WeeklyReviewJob(trades, botProvider, sender, new TelegramProperties(false, null, null, CHAT));
    }

    private static BadSqlGrammarException badSql() {
        return new BadSqlGrammarException("closed trades", SQL, new SQLException("syntax error near " + SQL));
    }

    private String sentText() throws Exception {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(sender).send(any(), anyString(), text.capture());
        return text.getValue();
    }

    private boolean loggedSomewhere(String fragment) {
        return logs.list.stream().anyMatch(event -> event.getFormattedMessage().contains(fragment)
                || (event.getThrowableProxy() != null && event.getThrowableProxy().getMessage().contains(fragment)));
    }

    @Test
    void theNightlyReviewShowsOnlyTheDatabaseExceptionsClass() throws Exception {
        when(executions.latenciesBetween(any(), any())).thenThrow(badSql());

        nightly().review(LocalDate.of(2026, 12, 15));

        String text = sentText();
        assertFalse(text.contains(SQL), text);
        assertFalse(text.contains("syntax error"), text);
        assertEquals("Daily review 2026-12-15 could not be built: database error: BadSqlGrammarException, "
                + "details in the log. Nothing stored; see the log.", text);
        assertTrue(loggedSomewhere(SQL), "the full message stays in the log");
    }

    @Test
    void theWeeklyReviewShowsOnlyTheDatabaseExceptionsClass() {
        when(trades.closedTradesR()).thenThrow(new DataAccessResourceFailureException("cannot connect to " + URL));

        String text = weekly().message(LocalDate.of(2026, 12, 13));

        assertFalse(text.contains(URL), text);
        assertTrue(text.endsWith("⚠ closed trades not available: database error: "
                + "DataAccessResourceFailureException, details in the log"), text);
        assertTrue(loggedSomewhere(URL), "the full message stays in the log");
    }

    @Test
    void theWeeklyReviewMasksSqlTextToo() {
        when(trades.closedTradesR()).thenThrow(badSql());

        String text = weekly().message(LocalDate.of(2026, 12, 13));

        assertFalse(text.contains(SQL), text);
        assertTrue(text.contains("database error: BadSqlGrammarException, details in the log"), text);
    }

    @Test
    void otherExceptionsKeepTheirMessageOrClassName() {
        assertEquals("db down", NightlyReviewJob.reason(new IllegalStateException("db down")));
        assertEquals("IllegalStateException", NightlyReviewJob.reason(new IllegalStateException(" ")));
        assertEquals("IllegalStateException", NightlyReviewJob.reason(new IllegalStateException()));
    }
}
