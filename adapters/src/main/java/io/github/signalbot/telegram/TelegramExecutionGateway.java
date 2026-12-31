package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.execution.ExecutionGateway;
import io.github.signalbot.execution.StopNeverLowered;
import io.github.signalbot.persistence.ExecutionStore;
import io.github.signalbot.persistence.ExecutionStore.ExecutionRow;
import io.github.signalbot.persistence.PositionGuardStore;
import io.github.signalbot.persistence.PositionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Sends an execution prompt with Executed / Skipped inline buttons. The stop and the sizing facts of a BUY
 * (D-002, D-003) are read from the execution row by id; the text is built by {@link ExecutionPromptFormatter}.
 * For a BUY of a held symbol whose stored guard stop is higher, the prompt also shows the stop the fill will keep
 * ({@link StopNeverLowered}). A stored guard row of a symbol the position store holds no shares of is not "the held
 * position" (as in {@code ExecutionService.guardsOfHeld}): the fill arms the BUY's own stop, so no kept stop is shown.
 */
@Component
@ConditionalOnProperty(prefix = "signalbot.telegram", name = "enabled", havingValue = "true")
public class TelegramExecutionGateway implements ExecutionGateway {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramExecutionGateway.class);

    private final SignalBotTelegramBot bot;
    private final TelegramSender sender;
    private final TelegramProperties props;
    private final ExecutionStore store;
    private final PositionGuardStore guardStore;
    /** The paper positions, to ignore a guard row that outlived its position; {@code null} = not wired. */
    private final ObjectProvider<PositionStore> positions;

    /** Without a guard store: no held stop is known, so a BUY prompt never shows a kept stop. */
    public TelegramExecutionGateway(SignalBotTelegramBot bot, TelegramSender sender, TelegramProperties props,
                                    ExecutionStore store) {
        this(bot, sender, props, store, null);
    }

    /**
     * Without a position store: every stored guard counts as held (as before AUTO-20261220-15, and as
     * {@code ExecutionService} does without one).
     */
    public TelegramExecutionGateway(SignalBotTelegramBot bot, TelegramSender sender, TelegramProperties props,
                                    ExecutionStore store, PositionGuardStore guardStore) {
        this(bot, sender, props, store, guardStore, null);
    }

    @Autowired
    public TelegramExecutionGateway(SignalBotTelegramBot bot, TelegramSender sender, TelegramProperties props,
                                    ExecutionStore store, PositionGuardStore guardStore,
                                    ObjectProvider<PositionStore> positions) {
        this.bot = bot;
        this.sender = sender;
        this.props = props;
        this.store = store;
        this.guardStore = guardStore;
        this.positions = positions;
    }

    @Override
    public void promptExecution(long executionId, String symbol, Action action, BigDecimal quantity, BigDecimal refPrice) {
        if (props.chatId() == null || props.chatId().isBlank()) {
            LOG.warn("No Telegram chat id; cannot prompt execution {}", executionId);
            return;
        }
        Optional<ExecutionRow> row = row(executionId);
        BigDecimal stop = row.map(ExecutionRow::stop).orElse(null);
        BigDecimal keptStop = action == Action.BUY && row.isPresent() ? keptStop(executionId, symbol, stop) : null;
        String text = ExecutionPromptFormatter.format(symbol, action, quantity, refPrice,
                stop, row.map(ExecutionRow::sizing).orElse(null),
                row.map(ExecutionRow::limitPrice).orElse(null), keptStop);
        send(executionId, text);
    }

    /** The same question and buttons, with how long the exit has been waiting and the current price (D-013). */
    @Override
    public void remindExit(long executionId, String symbol, Action action, BigDecimal quantity, BigDecimal refPrice,
                           BigDecimal lastPrice, Duration waiting) {
        if (props.chatId() == null || props.chatId().isBlank()) {
            LOG.warn("No Telegram chat id; cannot remind of exit {}", executionId);
            return;
        }
        send(executionId, ExecutionPromptFormatter.exitReminder(symbol, action, quantity, refPrice, lastPrice,
                waiting));
    }

    private void send(long executionId, String text) {
        InlineKeyboardButton executed = InlineKeyboardButton.builder()
                .text("Executed").callbackData("exec:FILL:" + executionId).build();
        InlineKeyboardButton skipped = InlineKeyboardButton.builder()
                .text("Skipped").callbackData("exec:SKIP:" + executionId).build();
        InlineKeyboardMarkup markup = InlineKeyboardMarkup.builder()
                .keyboard(List.of(List.of(executed, skipped)))
                .build();
        try {
            sender.sendMarkup(bot, props.chatId(), text, markup);
        } catch (Exception e) {
            LOG.warn("Failed to send execution prompt {}: {}", executionId, e.getMessage());
        }
    }

    /**
     * The held position's higher stop the fill will keep instead of {@code stop}, or {@code null}; {@code null} too
     * when the position store holds no shares of {@code symbol}. If the guards or the position cannot be read, the
     * prompt still goes out, without the kept-stop line.
     */
    private BigDecimal keptStop(long executionId, String symbol, BigDecimal stop) {
        if (guardStore == null) {
            return null;
        }
        try {
            if (!held(symbol)) {
                return null;
            }
            return StopNeverLowered.keptStop(symbol, stop, guardStore.findAllGuards()).orElse(null);
        } catch (RuntimeException e) {
            LOG.warn("Cannot read the stored guards or position for execution {}; "
                    + "prompting without the kept stop: {}", executionId, e.getMessage());
            return null;
        }
    }

    /** Whether {@code symbol} counts as held: shares in the position store, or no position store wired. */
    private boolean held(String symbol) {
        PositionStore positionStore = positions == null ? null : positions.getIfAvailable();
        if (positionStore == null) {
            return true;
        }
        return positionStore.find(symbol).map(p -> p.quantity() != null && p.quantity().signum() > 0).orElse(false);
    }

    /** The stored row; if it cannot be read, the prompt still goes out, without the sizing lines. */
    private Optional<ExecutionRow> row(long executionId) {
        try {
            Optional<ExecutionRow> row = store.find(executionId);
            if (row.isEmpty()) {
                LOG.warn("Execution {} not found; prompting without sizing facts", executionId);
            }
            return row;
        } catch (RuntimeException e) {
            LOG.warn("Cannot read execution {}; prompting without sizing facts: {}", executionId, e.getMessage());
            return Optional.empty();
        }
    }
}
