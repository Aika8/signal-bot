package io.github.signalbot.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Telegram switched on without a bot token or a chat id refuses to start, naming the property. */
class TelegramStartupCheckTest {

    private static final String SECRET_TOKEN = "123456:SECRET-token-value";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TelegramWiring.class);

    @Test
    void enabledWithEmptyTokenFailsNamingTheToken() {
        runner.withPropertyValues("signalbot.telegram.enabled=true", "signalbot.telegram.token=",
                "signalbot.telegram.chat-id=42").run(context -> {
                    assertNotNull(context.getStartupFailure());
                    assertTrue(causeChainMentions(context.getStartupFailure(), "signalbot.telegram.token"),
                            "failure should name the token property: " + context.getStartupFailure());
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void enabledWithEmptyOrBlankChatIdFailsNamingTheChatIdButNotTheToken(String chatId) {
        runner.withPropertyValues("signalbot.telegram.enabled=true", "signalbot.telegram.token=" + SECRET_TOKEN,
                "signalbot.telegram.chat-id=" + chatId).run(context -> {
                    Throwable failure = context.getStartupFailure();
                    assertNotNull(failure);
                    assertTrue(causeChainMentions(failure, "signalbot.telegram.chat-id"),
                            "failure should name the chat-id property: " + failure);
                    assertFalse(causeChainMentions(failure, SECRET_TOKEN), "failure must not leak the token");
                    assertFalse(causeChainMentions(failure, "SECRET"), "failure must not leak the token");
                });
    }

    @Test
    void enabledWithMissingChatIdFails() {
        runner.withPropertyValues("signalbot.telegram.enabled=true", "signalbot.telegram.token=" + SECRET_TOKEN)
                .run(context -> {
                    assertNotNull(context.getStartupFailure());
                    assertTrue(causeChainMentions(context.getStartupFailure(), "signalbot.telegram.chat-id"));
                    assertFalse(causeChainMentions(context.getStartupFailure(), SECRET_TOKEN));
                });
    }

    @Test
    void disabledWithBothEmptyStarts() {
        runner.withPropertyValues("signalbot.telegram.enabled=false", "signalbot.telegram.token=",
                "signalbot.telegram.chat-id=").run(context -> {
                    assertNull(context.getStartupFailure());
                    assertNotNull(context.getBean(TelegramStartupCheck.class));
                });
    }

    @Test
    void enabledWithTokenAndChatIdStarts() {
        runner.withPropertyValues("signalbot.telegram.enabled=true", "signalbot.telegram.token=1:x",
                "signalbot.telegram.chat-id=42").run(context -> {
                    assertNull(context.getStartupFailure());
                    assertNotNull(context.getBean(TelegramStartupCheck.class));
                });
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
