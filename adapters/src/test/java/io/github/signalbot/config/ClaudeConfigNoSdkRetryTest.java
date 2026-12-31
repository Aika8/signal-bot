package io.github.signalbot.config;

import com.anthropic.client.AnthropicClient;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.MessageCreateParams;
import io.github.signalbot.decision.FakeClaudeServer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** D-014: the SDK must not repeat a request on its own, because the budget would not see the extra attempts. */
class ClaudeConfigNoSdkRetryTest {

    @Test
    void anOverloadedAnswerIsOneRequest() {
        try (FakeClaudeServer api = new FakeClaudeServer().fails(529).fails(529).fails(529)) {
            AnthropicClient client = ClaudeConfig.withoutRetries(api.clientBuilder());
            MessageCreateParams params = MessageCreateParams.builder().model("claude-opus-5-5").maxTokens(10)
                    .addUserMessage("x").build();
            assertThrows(AnthropicServiceException.class, () -> client.messages().create(params));
            assertEquals(1, api.requests());
        }
    }
}
