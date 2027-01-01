package io.github.signalbot.config;

import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * The watchlist from configuration, capped at 10 symbols. When it is not empty it overrides the approved list of the
 * market scan ({@code LiveWatchlist}, D-018).
 */
@Validated
@ConfigurationProperties(prefix = "signalbot.watchlist")
public record WatchlistProperties(
        @Size(max = 10, message = "watchlist is limited to 10 symbols") List<String> symbols) implements Watchlist {

    public WatchlistProperties {
        symbols = symbols == null ? List.of() : List.copyOf(symbols);
    }
}
