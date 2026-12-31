package io.github.signalbot.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Verdict;
import io.github.signalbot.domain.port.DecisionEngine;
import io.github.signalbot.domain.port.DecisionFailedException;
import io.github.signalbot.domain.port.DecisionSkippedException;
import io.github.signalbot.persistence.DecisionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.function.Function;

/**
 * Calls Claude once per trigger, parses a strict-JSON verdict and stores the
 * request/response in the decisions table. If the call fails or the response
 * is unusable, the attempt is stored with action {@code ERROR} and a
 * {@link DecisionFailedException} is thrown: there is no fallback HOLD.
 * Once the Claude budget is used up nothing is asked or stored and a {@link DecisionSkippedException} is thrown.
 * Loaded only when {@code signalbot.claude.enabled=true}.
 */
@Component
@ConditionalOnProperty(prefix = "signalbot.claude", name = "enabled", havingValue = "true")
public class ClaudeDecisionEngine implements DecisionEngine {

    static final String ERROR_ACTION = "ERROR";

    private static final Logger LOG = LoggerFactory.getLogger(ClaudeDecisionEngine.class);

    private final Function<ClaudeRequest, String> claude;
    private final ClaudePromptBuilder promptBuilder;
    private final ClaudeVerdictParser parser;
    private final DecisionStore decisions;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** Without a clock: asks with the two prompts only, so the budget never sees a held symbol. */
    public ClaudeDecisionEngine(ClaudeClient claude, ClaudePromptBuilder promptBuilder,
                                ClaudeVerdictParser parser, DecisionStore decisions, ObjectMapper objectMapper) {
        this(request -> claude.complete(request.system(), request.user()), promptBuilder, parser, decisions,
                objectMapper, Clock.systemUTC());
    }

    @Autowired
    public ClaudeDecisionEngine(ClaudeClient claude, ClaudePromptBuilder promptBuilder,
                                ClaudeVerdictParser parser, DecisionStore decisions, ObjectMapper objectMapper,
                                Clock clock) {
        this(claude::complete, promptBuilder, parser, decisions, objectMapper, clock);
    }

    private ClaudeDecisionEngine(Function<ClaudeRequest, String> claude, ClaudePromptBuilder promptBuilder,
                                 ClaudeVerdictParser parser, DecisionStore decisions, ObjectMapper objectMapper,
                                 Clock clock) {
        this.claude = claude;
        this.promptBuilder = promptBuilder;
        this.parser = parser;
        this.decisions = decisions;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public Verdict decide(DecisionContext context) {
        String system = promptBuilder.systemPrompt();
        String user = promptBuilder.userPrompt(context);

        String responseText;
        try {
            responseText = claude.apply(ClaudeRequest.verdict(context, system, user));
        } catch (Exception e) {
            if (e instanceof ClaudeBudgetExceededException budget && budget.closed()) {
                throw new DecisionSkippedException(budget.getMessage(), budget);
            }
            // A message-less cause is named by its class, never "null" (same rule as LiveDecisionHandler.describe).
            String message = e.getMessage();
            String reason = "Claude call failed: "
                    + (message == null || message.isBlank() ? e.getClass().getSimpleName() : message);
            store(context, user, null, ERROR_ACTION, null, reason);
            throw new DecisionFailedException(reason, e);
        }

        ParsedVerdict parsed;
        try {
            parsed = parser.parse(responseText, context.symbol(), clock.instant());
        } catch (DecisionFailedException e) {
            store(context, user, responseText, ERROR_ACTION, null, e.getMessage());
            throw e;
        }
        store(context, user, responseText, parsed.verdict().action().name(),
                parsed.verdict().confidence(), parsed.whatChanged());
        return parsed.verdict();
    }

    private void store(DecisionContext ctx, String user, String responseText,
                       String action, Double confidence, String note) {
        try {
            String request = objectMapper.writeValueAsString(Map.of("user", user));
            String response = objectMapper.writeValueAsString(Map.of("text", responseText == null ? "" : responseText));
            decisions.record(ctx.symbol(), ctx.triggerReason(), request, response, action, confidence, note);
        } catch (Exception e) {
            LOG.warn("Failed to persist decision for {}: {}", ctx.symbol(), e.getMessage());
        }
    }
}
