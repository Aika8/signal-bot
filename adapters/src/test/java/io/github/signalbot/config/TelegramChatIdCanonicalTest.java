package io.github.signalbot.config;

import java.util.Map;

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
 * The bot matches incoming updates by comparing the configured chat id with {@code Long.toString} of the update's
 * chat id, so only the canonical spelling of a {@code long} can ever match: leading zeros, {@code -0}, a plus sign
 * or a number outside the {@code long} range would let verdicts out and drop every button press.
 */
class TelegramChatIdCanonicalTest {

    private static final String SECRET_TOKEN = "123456:SECRET-token-value";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TelegramWiring.class);

    private ApplicationContextRunner withExact(boolean enabled, String chatId) {
        return runner.withInitializer(ctx -> ctx.getEnvironment().getPropertySources().addFirst(
                new MapPropertySource("exact", Map.of(
                        "signalbot.telegram.enabled", String.valueOf(enabled),
                        "signalbot.telegram.token", SECRET_TOKEN,
                        "signalbot.telegram.chat-id", chatId))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"042", "-0", "00", "-042", "+42", "99999999999999999999", "-99999999999999999999",
            "9223372036854775808"})
    void enabledWithNonCanonicalChatIdFailsNamingThePropertyButNotTheToken(String chatId) {
        withExact(true, chatId).run(context -> {
            Throwable failure = context.getStartupFailure();
            assertNotNull(failure, "chat id '" + chatId + "' should be refused");
            assertTrue(causeChainMentions(failure, "signalbot.telegram.chat-id"),
                    "failure should name the chat-id property: " + failure);
            assertFalse(causeChainMentions(failure, SECRET_TOKEN), "failure must not leak the token");
            assertFalse(causeChainMentions(failure, "SECRET"), "failure must not leak the token");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "42", "-1001234567890", "9223372036854775807", "-9223372036854775808"})
    void enabledWithCanonicalChatIdStarts(String chatId) {
        withExact(true, chatId).run(context -> {
            assertNull(context.getStartupFailure());
            assertEquals(chatId, context.getBean(TelegramProperties.class).chatId());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"042", "-0", "00", "99999999999999999999"})
    void disabledWithNonCanonicalChatIdStarts(String chatId) {
        withExact(false, chatId).run(context -> assertNull(context.getStartupFailure()));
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
