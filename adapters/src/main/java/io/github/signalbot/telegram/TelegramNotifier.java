package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import io.github.signalbot.domain.model.Action;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.Notifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/** Pushes verdicts to the configured Telegram chat. Loaded only when the bot is enabled. */
@Component
@ConditionalOnProperty(prefix = "signalbot.telegram", name = "enabled", havingValue = "true")
public class TelegramNotifier implements Notifier {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramNotifier.class);
    /** The summary prefix {@code LiveDecisionHandler.reject} puts before the reason of a refused verdict. */
    private static final String REJECTED_PREFIX = "REJECTED:";

    private final SignalBotTelegramBot bot;
    private final TelegramSender sender;
    private final TelegramProperties props;

    public TelegramNotifier(SignalBotTelegramBot bot, TelegramSender sender, TelegramProperties props) {
        this.bot = bot;
        this.sender = sender;
        this.props = props;
    }

    @Override
    public void send(Verdict verdict, String contextSummary) {
        if (verdict.action() == Action.HOLD && !props.holdMessages()) {
            LOG.info("HOLD {} not pushed (signalbot.telegram.hold-messages=false): {}", verdict.symbol(),
                    verdict.rationale());
            return;
        }
        if (props.chatId() == null || props.chatId().isBlank()) {
            LOG.warn("No Telegram chat id configured; cannot push verdict for {}", verdict.symbol());
            return;
        }
        // Telegram refuses a message over its limit, so a long verdict goes out in parts, one call per part
        // (AUTO-20261127-4). A failed part stops the push, as NightlyReviewJob does: later parts out of context help
        // nobody, and the retry inside TelegramSender never resends parts already delivered.
        List<String> parts = TelegramText.split(format(verdict, contextSummary));
        for (int i = 0; i < parts.size(); i++) {
            try {
                sender.send(bot, props.chatId(), parts.get(i));
            } catch (Exception e) {
                LOG.warn("Failed to push verdict for {} (part {}/{}): {}; the remaining parts are not sent",
                        verdict.symbol(), i + 1, parts.size(), e.getMessage());
                return;
            }
        }
    }

    @Override
    public void alert(String symbol, String message) {
        deliver(symbol, message);
    }

    /** One push; a missing chat id or a failed send is logged and answered with {@code false}. */
    @Override
    public boolean deliver(String symbol, String message) {
        if (props.chatId() == null || props.chatId().isBlank()) {
            LOG.warn("No Telegram chat id configured; cannot push alert for {}: {}", symbol, message);
            return false;
        }
        try {
            sender.send(bot, props.chatId(), "\u26a0\ufe0f " + symbol + " \u2014 " + message);
            return true;
        } catch (Exception e) {
            LOG.warn("Failed to push alert for {}: {}", symbol, e.getMessage());
            return false;
        }
    }

    private static String format(Verdict v, String contextSummary) {
        // A rejected verdict leads with REJECTED (AUTO-20261201-11): the first line is what the phone banner shows,
        // and a refused trade must not read as a BUY/SELL instruction there. The reason is not repeated at the end.
        boolean rejected = contextSummary != null && contextSummary.startsWith(REJECTED_PREFIX);
        // An exit alert or a HOLD carries quantity zero and an exit alert repeats its rationale as the summary
        // (AUTO-20261201-12): " x0" and the repeated line only confuse the operator, so both are left out.
        boolean noQuantity = v.quantity() == null || v.quantity().signum() == 0;
        boolean noSummary = rejected || contextSummary == null || contextSummary.isBlank()
                || (v.rationale() != null && contextSummary.strip().equals(v.rationale().strip()));
        StringBuilder text = new StringBuilder();
        if (rejected) {
            text.append("REJECTED \u2014 ").append(v.action()).append(' ').append(v.symbol())
                    .append(" not taken: ").append(contextSummary.substring(REJECTED_PREFIX.length()).strip())
                    .append('\n');
        }
        text.append(v.action()).append(' ').append(v.symbol())
                .append(noQuantity ? "" : " x" + v.quantity().toPlainString())
                .append(v.entry() == null ? "" : " @ " + v.entry().toPlainString())
                .append("\nconfidence: ").append(v.confidence())
                .append("\n").append(v.rationale());
        if (!noSummary) {
            text.append('\n').append(contextSummary);
        }
        return text.toString();
    }
}
