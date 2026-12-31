package io.github.signalbot.decision;

import io.github.signalbot.domain.model.DecisionContext;
import io.github.signalbot.domain.model.Portfolio;

/**
 * One Claude completion and the budget that pays for it (D-014).
 *
 * @param bucket    which cap the call counts against
 * @param purpose   what the call is for
 * @param budgetKey the scan's own key for {@link ClaudeBucket#SCAN}; {@code null} for {@link ClaudeBucket#SIGNALS},
 *                  whose key is always the New York date at the moment of the attempt
 * @param symbol    the symbol the call is about, or {@code null}
 * @param held      whether {@code symbol} is a held position: only then may the call use the held reserve
 * @param system    the system prompt
 * @param user      the user prompt
 * @param maxTokens the output limit, thinking included; {@code null} means {@code signalbot.claude.max-tokens}
 */
public record ClaudeRequest(ClaudeBucket bucket, ClaudePurpose purpose, String budgetKey, String symbol,
                            boolean held, String system, String user, Long maxTokens) {

    public ClaudeRequest {
        if (bucket == ClaudeBucket.SCAN && (budgetKey == null || budgetKey.isBlank())) {
            throw new IllegalArgumentException("a SCAN call needs the key of its scan");
        }
        if (bucket == ClaudeBucket.SIGNALS && budgetKey != null) {
            throw new IllegalArgumentException("a SIGNALS call has no key of its own: its budget is the New York day");
        }
        if (maxTokens != null && maxTokens <= 0) {
            throw new IllegalArgumentException("maxTokens must be positive, was " + maxTokens);
        }
    }

    /** A verdict; a portfolio that is missing from the context means "not held". */
    public static ClaudeRequest verdict(DecisionContext context, String system, String user) {
        return new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.VERDICT, null, context.symbol(),
                holds(context.portfolio(), context.symbol()), system, user, null);
    }

    /** The nightly review: like a verdict on a symbol that is not held, it never uses the held reserve. */
    public static ClaudeRequest review(String system, String user) {
        return new ClaudeRequest(ClaudeBucket.SIGNALS, ClaudePurpose.REVIEW, null, null, false, system, user, null);
    }

    /** One call of a scan; every call with the same {@code scanKey} shares one cap. */
    public static ClaudeRequest scan(String scanKey, String symbol, String system, String user, long maxTokens) {
        return new ClaudeRequest(ClaudeBucket.SCAN, ClaudePurpose.SCAN, scanKey, symbol, false, system, user,
                maxTokens);
    }

    ClaudeRequest withDefaultMaxTokens(long defaultMaxTokens) {
        return maxTokens != null ? this
                : new ClaudeRequest(bucket, purpose, budgetKey, symbol, held, system, user, defaultMaxTokens);
    }

    private static boolean holds(Portfolio portfolio, String symbol) {
        return portfolio != null && portfolio.positions().stream()
                .anyMatch(p -> symbol.equals(p.secCode()) && p.quantity() != null && p.quantity().signum() > 0);
    }
}
