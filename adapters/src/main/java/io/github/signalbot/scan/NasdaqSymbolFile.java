package io.github.signalbot.scan;

import io.github.resilience4j.retry.annotation.Retry;
import io.github.signalbot.application.scan.ListedSecurity;
import io.github.signalbot.domain.port.SourceFailureException;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.Map;

/**
 * Downloads the Nasdaq Trader symbol file (public, no key), the only source that says which symbols are ETFs, test
 * issues, warrants and so on. A file with fewer than {@code minListings} rows is refused: without a complete file the
 * scan must fail, not run unfiltered (D-017).
 */
public class NasdaqSymbolFile {

    private final RestClient http;
    private final URI url;
    private final int minListings;

    public NasdaqSymbolFile(RestClient http, URI url, int minListings) {
        this.http = http;
        this.url = url;
        this.minListings = minListings;
    }

    /** Every listed security by {@link NasdaqTradedParser#key}. */
    @Retry(name = "nasdaq")
    public Map<String, ListedSecurity> securities() {
        Map<String, ListedSecurity> securities =
                NasdaqTradedParser.parse(http.get().uri(url).retrieve().body(String.class));
        if (securities.size() < minListings) {
            throw new SourceFailureException(NasdaqTradedParser.SOURCE, "only " + securities.size()
                    + " securities, at least " + minListings + " expected: the file is incomplete");
        }
        return securities;
    }
}
