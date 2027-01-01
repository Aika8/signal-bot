package io.github.signalbot.application.scan;

import java.util.Objects;

/**
 * Who issues a symbol.
 *
 * @param symbol   the ticker
 * @param name     the company's name; the same for every share class of one company
 * @param industry Finnhub's industry label, empty when it gave none
 * @param country  the company's country code, empty when unknown; recorded only
 */
public record CompanyProfile(String symbol, String name, String industry, String country) {

    public CompanyProfile {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(name, "name");
        industry = industry == null ? "" : industry.strip();
        country = country == null ? "" : country.strip();
    }
}
