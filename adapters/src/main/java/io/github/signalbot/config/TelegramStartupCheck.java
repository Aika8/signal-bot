package io.github.signalbot.config;

import org.springframework.stereotype.Component;

/**
 * Startup guard for {@code signalbot.telegram.enabled=true}: a bot without a token or a chat id would start and
 * silently serve nobody (every verdict, alert and confirm prompt dropped with a WARN). Fail fast instead, naming
 * the missing property and never the token's value. With Telegram disabled nothing is checked.
 *
 * <p>Lives here and not in the {@link TelegramProperties} constructor on purpose: code and tests may still build
 * an enabled properties object with a blank chat id.
 */
@Component
public class TelegramStartupCheck {

    static final String TOKEN_PROPERTY = "signalbot.telegram.token";
    static final String CHAT_ID_PROPERTY = "signalbot.telegram.chat-id";

    public TelegramStartupCheck(TelegramProperties properties) {
        if (!properties.enabled()) {
            return;
        }
        if (isBlank(properties.token())) {
            throw new IllegalStateException(missing(TOKEN_PROPERTY, "TELEGRAM_BOT_TOKEN"));
        }
        if (isBlank(properties.chatId())) {
            throw new IllegalStateException(missing(CHAT_ID_PROPERTY, "TELEGRAM_CHAT_ID"));
        }
    }

    private static String missing(String property, String env) {
        return "signalbot.telegram.enabled=true but " + property + " is empty. Set " + env
                + " or set signalbot.telegram.enabled to false.";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
