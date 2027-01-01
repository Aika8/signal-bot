package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;

import java.util.List;

/** Sends plain text of any length to the configured chat; without a bot or a chat id it is only logged. */
@Component
public class OperatorChat {

    private static final Logger LOG = LoggerFactory.getLogger(OperatorChat.class);

    private final ObjectProvider<SignalBotTelegramBot> bot;
    private final TelegramSender sender;
    private final TelegramProperties telegram;

    public OperatorChat(ObjectProvider<SignalBotTelegramBot> bot, TelegramSender sender, TelegramProperties telegram) {
        this.bot = bot;
        this.sender = sender;
        this.telegram = telegram;
    }

    public void send(String text) {
        send(text, null);
    }

    /** With buttons under the last part of the text; {@code null} = none. */
    public void send(String text, InlineKeyboardMarkup buttons) {
        SignalBotTelegramBot activeBot = bot.getIfAvailable();
        if (activeBot == null || telegram.chatId() == null || telegram.chatId().isBlank()) {
            LOG.info("Not pushed (no Telegram chat):\n{}", text);
            return;
        }
        List<String> parts = TelegramText.split(text);
        for (int i = 0; i < parts.size(); i++) {
            try {
                if (buttons != null && i == parts.size() - 1) {
                    sender.sendMarkup(activeBot, telegram.chatId(), parts.get(i), buttons);
                } else {
                    sender.send(activeBot, telegram.chatId(), parts.get(i));
                }
            } catch (Exception e) {
                LOG.warn("Failed to push part {}/{}: {}; the remaining parts are not sent", i + 1, parts.size(),
                        e.getMessage());
                return;
            }
        }
    }
}
