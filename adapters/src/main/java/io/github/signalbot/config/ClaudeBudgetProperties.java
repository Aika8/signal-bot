package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * The hard cap on Claude spend (D-014), in USD. Checked at startup: every amount is positive (the reserve may be 0 =
 * no reserve) and the reserve is below the daily cap.
 *
 * @param signalsPerDayUsd    cap for verdicts and the nightly review per America/New_York calendar day
 * @param scanUsd             cap for one weekly scan
 * @param heldReserveUsd      part of {@code signalsPerDayUsd} that only verdicts on held symbols may use
 * @param dryRunCharsPerToken dry run only: prompt characters per input token (an estimate, not a bound)
 * @param dryRunOutputTokens  dry run only: assumed output tokens of one verdict, thinking included
 * @param prices              price list by model id
 */
@ConfigurationProperties(prefix = "signalbot.claude.budget")
public record ClaudeBudgetProperties(
        BigDecimal signalsPerDayUsd,
        BigDecimal scanUsd,
        BigDecimal heldReserveUsd,
        BigDecimal dryRunCharsPerToken,
        long dryRunOutputTokens,
        Map<String, Price> prices) {

    private static final String PREFIX = "signalbot.claude.budget.";

    public ClaudeBudgetProperties {
        positive(signalsPerDayUsd, "signals-per-day-usd");
        positive(scanUsd, "scan-usd");
        positive(dryRunCharsPerToken, "dry-run-chars-per-token");
        if (dryRunOutputTokens <= 0) {
            throw new IllegalArgumentException(PREFIX + "dry-run-output-tokens must be positive, was "
                    + dryRunOutputTokens);
        }
        if (heldReserveUsd == null || heldReserveUsd.signum() < 0) {
            throw new IllegalArgumentException(PREFIX + "held-reserve-usd must be >= 0 (0 = no reserve), was "
                    + heldReserveUsd);
        }
        if (heldReserveUsd.compareTo(signalsPerDayUsd) >= 0) {
            throw new IllegalArgumentException(PREFIX + "held-reserve-usd must be below signals-per-day-usd ("
                    + signalsPerDayUsd + "), was " + heldReserveUsd);
        }
        prices = prices == null ? Map.of() : Map.copyOf(prices);
    }

    private static void positive(BigDecimal value, String name) {
        if (value == null || value.signum() <= 0) {
            throw new IllegalArgumentException(PREFIX + name + " must be positive, was " + value);
        }
    }

    /**
     * What one model costs, in USD per million tokens. Costs are rounded up to a millionth of a dollar, so the sum of
     * many calls is never understated.
     *
     * @param cacheWrite writing the prompt cache (5-minute entries); requests set no cache today
     * @param cacheRead  reading the prompt cache
     */
    public record Price(BigDecimal input, BigDecimal output, BigDecimal cacheWrite, BigDecimal cacheRead) {

        private static final int USD_SCALE = 6;

        public Price {
            positive(input, "prices.<model>.input");
            positive(output, "prices.<model>.output");
            positive(cacheWrite, "prices.<model>.cache-write");
            positive(cacheRead, "prices.<model>.cache-read");
        }

        public BigDecimal cost(long inputTokens, long outputTokens, long cacheWriteTokens, long cacheReadTokens) {
            return perMillion(input.multiply(BigDecimal.valueOf(inputTokens))
                    .add(output.multiply(BigDecimal.valueOf(outputTokens)))
                    .add(cacheWrite.multiply(BigDecimal.valueOf(cacheWriteTokens)))
                    .add(cacheRead.multiply(BigDecimal.valueOf(cacheReadTokens))));
        }

        /** The most a call can cost: every input token at the dearest input rate, every output token used. */
        public BigDecimal worstCase(long maxInputTokens, long maxOutputTokens) {
            return perMillion(input.max(cacheWrite).max(cacheRead).multiply(BigDecimal.valueOf(maxInputTokens))
                    .add(output.multiply(BigDecimal.valueOf(maxOutputTokens))));
        }

        private static BigDecimal perMillion(BigDecimal amount) {
            return amount.movePointLeft(6).setScale(USD_SCALE, RoundingMode.CEILING);
        }
    }
}
