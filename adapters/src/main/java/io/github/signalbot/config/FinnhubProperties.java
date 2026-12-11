package io.github.signalbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Finnhub token and base URL. {@code enabled} gates the live adapters.
 *
 * <p>The adapters are switched on by {@code @ConditionalOnProperty(havingValue = "true")}, which matches only the
 * literal {@code true} (any case), while a plain {@code boolean} would also bind {@code 1}, {@code yes} and
 * {@code on} as {@code true}. Then {@link #enabled()} would say "on" with no Finnhub bean behind it, and the
 * autonomous loop would start with the D-006 earnings blackout silently skipped. So Spring binds the raw text and
 * anything but {@code true}/{@code false} stops the start (D-011, fail fast). Missing means {@code false}.
 */
@ConfigurationProperties(prefix = "signalbot.finnhub")
public record FinnhubProperties(boolean enabled, String token, String baseUrl) {

    static final String ENABLED_PROPERTY = "signalbot.finnhub.enabled";

    /** The constructor Spring binds: {@code enabled} as written in the configuration. */
    @ConstructorBinding
    public FinnhubProperties(String enabled, String token, String baseUrl) {
        this(parseEnabled(enabled), token, baseUrl);
    }

    private static boolean parseEnabled(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        if ("true".equalsIgnoreCase(raw)) {
            return true;
        }
        if ("false".equalsIgnoreCase(raw)) {
            return false;
        }
        throw new IllegalArgumentException(ENABLED_PROPERTY + " must be true or false, was '" + raw
                + "' (the Finnhub adapters load only on the literal 'true')");
    }
}
