package io.github.signalbot.decision;

import com.anthropic.client.AnthropicClient;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.CredentialResolutionException;
import com.anthropic.errors.NoCredentialsException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlock;
import com.anthropic.models.messages.Usage;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.config.ClaudeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.stream.Collectors;

/**
 * The only place that calls Claude. Every attempt, a retry included, first reserves its worst case in
 * {@link ClaudeBudget} (D-014); the SDK's own retries are off ({@code ClaudeConfig}). Loaded only when the engine is
 * enabled.
 */
@Component
@ConditionalOnProperty(prefix = "signalbot.claude", name = "enabled", havingValue = "true")
public class ClaudeClient {

    private static final Logger LOG = LoggerFactory.getLogger(ClaudeClient.class);
    private static final int REQUEST_TIMEOUT = 408;
    private static final int OVERLOADED = 529;

    private final AnthropicClient client;
    private final ClaudeProperties props;
    private final ClaudeBudget budget;

    public ClaudeClient(AnthropicClient client, ClaudeProperties props, ClaudeBudget budget) {
        this.client = client;
        this.props = props;
        this.budget = budget;
    }

    /** A verdict on a symbol that is not known to be held; use {@link #complete(ClaudeRequest)} to say more. */
    @Retry(name = "claude")
    @CircuitBreaker(name = "claude")
    public String complete(String system, String user) {
        return attempt(new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, null, false, system,
                user, null));
    }

    /**
     * @return the text of the answer
     * @throws ClaudeBudgetExceededException when the call does not fit its budget; no call was made
     * @throws ClaudeAnswerException         when Claude's answer was cut off or declined; it was paid for
     */
    @Retry(name = "claude")
    @CircuitBreaker(name = "claude")
    public String complete(ClaudeRequest request) {
        return attempt(request);
    }

    private String attempt(ClaudeRequest rawRequest) {
        ClaudeRequest request = rawRequest.withDefaultMaxTokens(props.maxTokens());
        MessageCreateParams params = MessageCreateParams.builder()
                .model(props.model())
                .maxTokens(request.maxTokens())
                .system(request.system())
                .addUserMessage(request.user())
                .build();
        long reservation = budget.reserve(request);
        Message response;
        try {
            response = client.messages().create(params);
        } catch (AnthropicServiceException e) {
            if (notBilled(e.statusCode())) {
                budget.release(reservation);
            } else {
                budget.unknown(reservation);
            }
            throw e;
        } catch (NoCredentialsException | CredentialResolutionException e) {
            // Nothing was sent.
            budget.release(reservation);
            throw e;
        } catch (RuntimeException | Error e) {
            // Timeout, broken connection, unreadable answer: it may have been processed and billed.
            budget.unknown(reservation);
            throw e;
        }
        settle(reservation, response);
        refuseUnusable(response, request.maxTokens());
        return response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(TextBlock::text)
                .collect(Collectors.joining("\n"));
    }

    /**
     * Refused before the model ran: a client error or "overloaded". Any other server error (500, 504) can come after
     * the model worked, so it is not assumed to be free.
     */
    private static boolean notBilled(int status) {
        return status == OVERLOADED || (status >= 400 && status < 500 && status != REQUEST_TIMEOUT);
    }

    private void settle(long reservation, Message response) {
        TokenUsage usage;
        try {
            Usage u = response.usage();
            usage = new TokenUsage(u.inputTokens(), u.outputTokens(), u.cacheCreationInputTokens().orElse(0L),
                    u.cacheReadInputTokens().orElse(0L));
        } catch (RuntimeException e) {
            LOG.warn("Claude's answer carries no usable token usage; its full reservation keeps counting: {}",
                    e.getMessage());
            budget.unknown(reservation);
            return;
        }
        budget.settle(reservation, usage);
    }

    private static void refuseUnusable(Message response, long maxTokens) {
        StopReason reason = response.stopReason().orElse(null);
        if (StopReason.MAX_TOKENS.equals(reason)) {
            throw new ClaudeAnswerException("answer cut off at max_tokens (" + maxTokens + ")");
        }
        if (StopReason.REFUSAL.equals(reason)) {
            throw new ClaudeAnswerException("Claude declined to answer" + response.stopDetails()
                    .flatMap(details -> details.category())
                    .map(category -> " (" + category + ")").orElse(""));
        }
    }
}
