package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.decision.ClaudeBudget;
import io.github.signalbot.decision.ClaudePromptBuilder;
import io.github.signalbot.decision.ClaudeRequest;
import io.github.signalbot.domain.model.DecisionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Counts the Claude call a dry-run trigger would have made (D-014): builds the real prompt from the real context and
 * records its estimated cost. Has no way to call Claude and works with {@code CLAUDE_ENABLED=false}. A prompt that
 * cannot be built is still counted, without an estimate.
 */
@Component
public class DryRunRecorder {

    private static final Logger LOG = LoggerFactory.getLogger(DryRunRecorder.class);

    private final ContextAssembler assembler;
    private final ClaudePromptBuilder promptBuilder;
    private final ClaudeBudget budget;

    public DryRunRecorder(ContextAssembler assembler, ClaudePromptBuilder promptBuilder, ClaudeBudget budget) {
        this.assembler = assembler;
        this.promptBuilder = promptBuilder;
        this.budget = budget;
    }

    /** Never throws: a dry run only observes. */
    public void record(TriggerSignal signal) {
        ClaudeRequest prompt = null;
        try {
            DecisionContext context = assembler.assemble(signal.symbol(), signal.reason(), null);
            prompt = ClaudeRequest.verdict(context, promptBuilder.systemPrompt(), promptBuilder.userPrompt(context));
        } catch (RuntimeException e) {
            LOG.warn("DRY-RUN {}: the prompt could not be built, counting the call without an estimate: {}",
                    signal.symbol(), e.getMessage());
        }
        try {
            budget.recordDryRun(signal.symbol(), prompt);
        } catch (RuntimeException e) {
            LOG.error("DRY-RUN {}: the would-be Claude call was not counted", signal.symbol(), e);
        }
    }
}
