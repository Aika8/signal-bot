package io.github.signalbot.config;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Telegram switched on with a chat id that is not a whole number refuses to start: incoming updates are matched by
 * number, so a {@code @username} or a padded value would silently drop every button press.
 */
class TelegramChatIdFormatTest {

    private static final String SECRET_TOKEN = "123456:SECRET-token-value";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TelegramWiring.class);

    /** Sets the properties verbatim: {@code withPropertyValues} would trim the padded chat ids. */
    private ApplicationContextRunner withExact(boolean enabled, String chatId) {
        return runner.withInitializer(ctx -> ctx.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("exact", Map.of(
                        "signalbot.telegram.enabled", String.valueOf(enabled),
                        "signalbot.telegram.token", SECRET_TOKEN,
                        "signalbot.telegram.chat-id", chatId))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"@my_channel", "abc", "42x", " 42", "42 ", "4 2"})
    void enabledWithNonNumericChatIdFailsNamingThePropertyButNotTheToken(String chatId) {
        withExact(true, chatId).run(context -> {
            Throwable failure = context.getStartupFailure();
            assertNotNull(failure, "chat id '" + chatId + "' should be refused");
            assertTrue(causeChainMentions(failure, "signalbot.telegram.chat-id"),
                    "failure should name the chat-id property: " + failure);
            assertTrue(causeChainMentions(failure, "must be the numeric chat id"),
                    "failure should say the chat id must be numeric: " + failure);
            assertFalse(causeChainMentions(failure, SECRET_TOKEN), "failure must not leak the token");
            assertFalse(causeChainMentions(failure, "SECRET"), "failure must not leak the token");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"42", "-1001234567890", "0"})
    void enabledWithNumericChatIdStarts(String chatId) {
        withExact(true, chatId).run(context -> {
            assertNull(context.getStartupFailure());
            assertEquals(chatId, context.getBean(TelegramProperties.class).chatId());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"@my_channel", "abc", "42x", " 42", "42 ", "4 2"})
    void disabledWithAnyChatIdStarts(String chatId) {
        withExact(false, chatId).run(context -> {
            assertNull(context.getStartupFailure());
            assertNotNull(context.getBean(TelegramStartupCheck.class));
        });
    }

    @Test
    void paddedChatIdReachesTheCheckUntrimmed() {
        withExact(true, " 42").run(context ->
                assertTrue(causeChainMentions(context.getStartupFailure(), "was ' 42'"),
                        "the padded value should be refused as is: " + context.getStartupFailure()));
    }

    private static boolean causeChainMentions(Throwable t, String text) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c.getMessage() != null && c.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(TelegramProperties.class)
    @Import(TelegramStartupCheck.class)
    static class TelegramWiring {
    }
}
