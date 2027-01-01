package io.github.signalbot.decision;

/** Tokens of one call, as the API bills them; thinking is part of {@code output}. */
public record TokenUsage(long input, long output, long cacheWrite, long cacheRead) {
}
