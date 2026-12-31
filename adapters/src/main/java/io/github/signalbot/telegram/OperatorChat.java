package io.github.signalbot.telegram;

import io.github.signalbot.config.TelegramProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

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
        SignalBotTelegramBot activeBot = bot.getIfAvailable();
        if (activeBot == null || telegram.chatId() == null || telegram.chatId().isBlank()) {
            LOG.info("Not pushed (no Telegram chat):\n{}", text);
            return;
        }
        List<String> parts = TelegramText.split(text);
        for (int i = 0; i < parts.size(); i++) {
            try {
                sender.send(activeBot, telegram.chatId(), parts.get(i));
            } catch (Exception e) {
                LOG.warn("Failed to push part {}/{}: {}; the remaining parts are not sent", i + 1, parts.size(),
                        e.getMessage());
                return;
            }
        }
    }
}
