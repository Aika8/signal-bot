package io.github.signalbot.scan;

import io.github.signalbot.application.scan.CompanyProfile;
import io.github.signalbot.persistence.CompanyProfileStore;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Company profiles through the database cache: Finnhub is asked only for a symbol with no profile younger than the
 * cache period. Each answer is stored at once, so a scan that fails half-way does not start over.
 */
public class CompanyProfiles {

    private final CompanyProfileStore store;
    private final FinnhubProfileClient client;
    private final Duration maxAge;
    private final Clock clock;

    public CompanyProfiles(CompanyProfileStore store, FinnhubProfileClient client, int cacheDays, Clock clock) {
        this.store = store;
        this.client = client;
        this.maxAge = Duration.ofDays(cacheDays);
        this.clock = clock;
    }

    /** The profiles by symbol; a symbol Finnhub does not know is absent (and asked again next time). */
    public Map<String, CompanyProfile> of(Collection<String> symbols) {
        Instant now = clock.instant();
        Map<String, CompanyProfile> profiles = new HashMap<>(store.fetchedAfter(now.minus(maxAge)));
        profiles.keySet().retainAll(symbols);
        for (String symbol : symbols) {
            if (!profiles.containsKey(symbol)) {
                client.profile(symbol).ifPresent(profile -> {
                    store.save(profile, now);
                    profiles.put(symbol, profile);
                });
            }
        }
        return profiles;
    }
}
