package io.github.signalbot.decision;

/**
 * Claude answered, and was paid, but the answer is not usable: cut off at {@code max_tokens} or declined. Not
 * retried: the same request would be paid for again.
 */
public class ClaudeAnswerException extends RuntimeException {

    public ClaudeAnswerException(String message) {
        super(message);
    }
}
