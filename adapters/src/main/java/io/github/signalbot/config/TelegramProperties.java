package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Telegram bot settings. {@code enabled} gates the bot and verdict push.
 *
 * @param holdMessages whether a HOLD verdict is pushed; off in {@code application.yml} (D-015), a HOLD stays in the
 *                     log and in the {@code decisions} table
 */
@ConfigurationProperties(prefix = "signalbot.telegram")
public record TelegramProperties(boolean enabled, String token, String username, String chatId,
                                 boolean holdMessages) {

    @ConstructorBinding
    public TelegramProperties {
    }

    /** With HOLD messages, as before D-015. */
    public TelegramProperties(boolean enabled, String token, String username, String chatId) {
        this(enabled, token, username, chatId, true);
    }
}
