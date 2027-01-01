package io.github.signalbot.scan;

import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.config.AlpacaProperties;
import io.github.signalbot.config.FinnhubProperties;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.ScanProperties;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.decision.ClaudeClient;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.news.FinnhubNewsMapper;
import io.github.signalbot.persistence.CompanyProfileStore;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.PickStore;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.ScanStore;
import io.github.signalbot.persistence.WatchlistStore;
import io.github.signalbot.telegram.OperatorChat;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;

/**
 * The market scan, wired only with {@code signalbot.scan.enabled=true} ({@code SCAN_ENABLED}): without it there is
 * neither the weekly job nor anything for {@code /scan} to start (D-017).
 *
 * <p>The scan gets its own HTTP clients with timeouts, so a hanging request ends the scan with a reason instead of
 * holding its only thread, and every later scan, for ever.
 */
@Configuration
@ConditionalOnProperty(prefix = "signalbot.scan", name = "enabled", havingValue = "true")
public class ScanConfig {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(60);

    /** Fails the start when a source the scan cannot do without is off. */
    public ScanConfig(AlpacaProperties alpaca, FinnhubProperties finnhub) {
        if (!alpaca.enabled() || !finnhub.enabled()) {
            throw new IllegalStateException("SCAN_ENABLED=true needs ALPACA_ENABLED=true (daily bars) and "
                    + "FINNHUB_ENABLED=true (sectors); set them or SCAN_ENABLED=false");
        }
    }

    @Bean
    public ScanAlpacaRequests scanAlpacaRequests(RestClient alpacaTradingRestClient, RestClient alpacaDataRestClient) {
        return new ScanAlpacaRequests(withTimeouts(alpacaTradingRestClient), withTimeouts(alpacaDataRestClient));
    }

    @Bean
    public ScanMarketData scanMarketData(ScanAlpacaRequests requests) {
        return new ScanMarketData(requests);
    }

    @Bean
    public NasdaqSymbolFile nasdaqSymbolFile(ScanProperties props) {
        return new NasdaqSymbolFile(withTimeouts(RestClient.create()), props.symbolFileUrl(), props.minListings());
    }

    @Bean
    public FinnhubProfileClient finnhubProfileClient(RestClient finnhubRestClient, FinnhubProperties finnhub,
                                                     RateLimiterRegistry limiters) {
        return new FinnhubProfileClient(withTimeouts(finnhubRestClient), finnhub.token(), limiters);
    }

    @Bean
    public CompanyProfiles companyProfiles(CompanyProfileStore store, FinnhubProfileClient client,
                                           ScanProperties props, Clock clock) {
        return new CompanyProfiles(store, client, props.profileCacheDays(), clock);
    }

    @Bean
    public MarketScan marketScan(ScanMarketData market, NasdaqSymbolFile symbolFile, CompanyProfiles profiles,
                                 PortfolioReader portfolio, FxConverter fx, FeeModel feeModel, RiskLimits risk,
                                 ScanProperties props, ScanStore store, Clock clock) {
        return new MarketScan(market, symbolFile, profiles, portfolio, fx, feeModel, risk, props, store, clock);
    }

    @Bean
    public FinnhubDossierClient finnhubDossierClient(RestClient finnhubRestClient, FinnhubProperties finnhub,
                                                     RateLimiterRegistry limiters, FinnhubNewsMapper newsMapper) {
        return new FinnhubDossierClient(withTimeouts(finnhubRestClient), finnhub.token(), limiters, newsMapper);
    }

    @Bean
    public PickReview pickReview(ObjectProvider<ClaudeClient> claude, FinnhubDossierClient finnhub, PickStore picks,
                                 WatchlistStore watchlist, PositionStore positions, PickReview.Prompter prompter,
                                 Clock clock, WatchlistProperties configured) {
        ClaudeClient client = claude.getIfAvailable();
        return new PickReview(client == null ? null : client::complete, finnhub, picks, watchlist, positions, prompter,
                clock, configured);
    }

    @Bean
    public ScanLauncher scanLauncher(MarketScan scan, PickReview review) {
        return new ScanLauncher(scan, review::review);
    }

    @Bean
    public ScanJob scanJob(ScanLauncher launcher, OperatorChat chat) {
        return new ScanJob(launcher, chat);
    }

    private static RestClient withTimeouts(RestClient client) {
        ClientHttpRequestFactory factory = ClientHttpRequestFactoryBuilder.detect().build(
                ClientHttpRequestFactorySettings.defaults()
                        .withConnectTimeout(CONNECT_TIMEOUT).withReadTimeout(READ_TIMEOUT));
        return client.mutate().requestFactory(factory).build();
    }
}
