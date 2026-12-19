package io.github.signalbot.config;

import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Startup guard for {@code signalbot.telegram.enabled=true}: a bot without a token or a chat id would start and
 * silently serve nobody (every verdict, alert and confirm prompt dropped with a WARN). Fail fast instead, naming
 * the missing property and never the token's value. With Telegram disabled nothing is checked.
 *
 * <p>Lives here and not in the {@link TelegramProperties} constructor on purpose: code and tests may still build
 * an enabled properties object with a blank chat id.
 *
 * <p>The chat id must be the numeric chat id (an optionally negative whole number, untrimmed): incoming updates
 * are matched by number, so a {@code @username} or a padded value would let verdicts out but drop every button
 * press and typed fill price as "not the configured chat". For the same reason it must be spelled exactly as
 * {@code Long.toString} would spell it: {@code 042}, {@code -0} or a number outside the {@code long} range is
 * refused too.
 */
@Component
public class TelegramStartupCheck {

    static final String TOKEN_PROPERTY = "signalbot.telegram.token";
    static final String CHAT_ID_PROPERTY = "signalbot.telegram.chat-id";

    private static final Pattern NUMERIC_CHAT_ID = Pattern.compile("-?[0-9]+");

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
        if (!isCanonicalLong(properties.chatId())) {
            throw new IllegalStateException(CHAT_ID_PROPERTY
                    + " must be the numeric chat id (e.g. 123456789 or -1001234567890), was '"
                    + properties.chatId() + "'. Set TELEGRAM_CHAT_ID to the number, without spaces or a @username,"
                    + " or set signalbot.telegram.enabled to false.");
        }
    }

    private static String missing(String property, String env) {
        return "signalbot.telegram.enabled=true but " + property + " is empty. Set " + env
                + " or set signalbot.telegram.enabled to false.";
    }

    /**
     * The bot compares the configured value with {@code Long.toString} of the update's chat id, so only the
     * canonical spelling of a {@code long} can ever match: no leading zeros, no {@code -0}, no plus sign, nothing
     * outside the {@code long} range.
     */
    private static boolean isCanonicalLong(String value) {
        if (!NUMERIC_CHAT_ID.matcher(value).matches()) {
            return false;
        }
        try {
            return Long.toString(Long.parseLong(value)).equals(value);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
