package io.github.signalbot.scan;

import io.github.signalbot.application.scan.CompanyProfile;
import io.github.signalbot.application.scan.ListedSecurity;
import io.github.signalbot.application.scan.ListingClass;
import io.github.signalbot.application.scan.ListingClassifier;
import io.github.signalbot.application.scan.MarketScanRule;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.application.scan.ScanStage;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.ScanProperties;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.market.AlpacaBarsQuery;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.ScanStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Scans every US-listed common stock and gives the shortlist (D-017). It only reads and records: no watchlist, no
 * verdict and no execution is touched. Runs for minutes, so callers use {@link ScanLauncher}, never a scheduler or
 * Telegram thread.
 *
 * <p>Complete data or no shortlist (D-001): a failed source, too few symbols with bars or bars that miss the last
 * session end the run as {@link ScanStatus#FAILED} with the reason.
 */
public class MarketScan {

    /** A scan is already going; the second one was not started. */
    public static class AlreadyRunningException extends IllegalStateException {
        AlreadyRunningException() {
            super("a market scan is already running");
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(MarketScan.class);
    private static final DateTimeFormatter KEY =
            DateTimeFormatter.ofPattern("'scan-'yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC);
    private static final String BENCHMARK = "SPY";
    /** Calendar days of bars asked for: about 40 sessions, enough for {@link MarketScanRule#MIN_BARS} on one page. */
    static final int LOOKBACK_DAYS = 60;
    /** Seconds per profile at the {@code finnhub-scan} pace; only for the progress message. */
    private static final double SECONDS_PER_PROFILE = 1.5;

    private final ScanMarketData market;
    private final NasdaqSymbolFile symbolFile;
    private final CompanyProfiles profiles;
    private final PortfolioReader portfolio;
    private final FxConverter fx;
    private final FeeModel feeModel;
    private final RiskLimits risk;
    private final ScanProperties props;
    private final ScanStore store;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean();

    public MarketScan(ScanMarketData market, NasdaqSymbolFile symbolFile, CompanyProfiles profiles,
                      PortfolioReader portfolio, FxConverter fx, FeeModel feeModel, RiskLimits risk,
                      ScanProperties props, ScanStore store, Clock clock) {
        this.market = market;
        this.symbolFile = symbolFile;
        this.profiles = profiles;
        this.portfolio = portfolio;
        this.fx = fx;
        this.feeModel = feeModel;
        this.risk = risk;
        this.props = props;
        this.store = store;
        this.clock = clock;
    }

    /**
     * Runs one scan to the end and records it.
     *
     * @param progress gets a short line when a long part starts
     * @return the run, done or failed; a failed source is a result, not an exception
     * @throws AlreadyRunningException when another scan is going
     */
    public ScanRun run(ScanTrigger trigger, Consumer<String> progress) {
        if (!running.compareAndSet(false, true)) {
            throw new AlreadyRunningException();
        }
        try {
            Instant started = clock.instant();
            String key = KEY.format(started);
            store.start(key, trigger, started, props.limits(), risk.riskPerTradePct());
            LOG.info("Market scan {} started ({})", key, trigger);
            ScanRun run;
            try {
                ScanRun.Result result = scan(progress);
                run = new ScanRun(key, trigger, started, clock.instant(), ScanStatus.DONE, null, result);
                store.finish(run);
            } catch (RuntimeException e) {
                LOG.error("Market scan {} failed", key, e);
                run = new ScanRun(key, trigger, started, clock.instant(), ScanStatus.FAILED, reason(e), null);
                store.finish(run);
            }
            LOG.info("Market scan {}: {}, {} on the shortlist", key, run.status(), run.shortlist().size());
            return run;
        } finally {
            running.set(false);
        }
    }

    private ScanRun.Result scan(Consumer<String> progress) {
        // "One share fits 1R" is a BUY's question, so a rate too old for a BUY (D-016) is too old here.
        fx.staleReason().ifPresent(reason -> {
            throw new SourceFailureException("fx", reason);
        });
        LocalDate today = LocalDate.now(clock.withZone(AlpacaBarsQuery.NEW_YORK));
        LocalDate from = today.minusDays(LOOKBACK_DAYS);
        MarketScanRule.Account account = new MarketScanRule.Account(portfolio.read().totalValueKzt(),
                fx.rateOf(Ccy.USD), risk, (qty, kzt) -> feeModel.compute(Venue.US, qty, kzt).totalKzt());
        MarketScanRule rule = new MarketScanRule(props.limits(), account);

        LocalDate session = market.lastCompletedSession(today);
        BigDecimal spyClose = benchmarkClose(from, today, session);

        Map<String, ListedSecurity> listings = symbolFile.securities();
        List<String> tradable = List.copyOf(market.tradableSymbols());
        Map<String, ListedSecurity> common = new TreeMap<>();
        Map<ListingClass, Integer> excluded = new EnumMap<>(ListingClass.class);
        for (String symbol : tradable) {
            ListedSecurity security = listings.get(NasdaqTradedParser.key(symbol));
            ListingClass kind = ListingClassifier.classify(security);
            if (kind == ListingClass.COMMON_STOCK) {
                common.put(symbol, security);
            } else {
                excluded.merge(kind, 1, Integer::sum);
            }
        }
        if (common.size() < props.minCommonStocks()) {
            throw new SourceFailureException("listings",
                    "only " + common.size() + " common stocks in both Alpaca's list"
                    + " and the Nasdaq symbol file, at least " + props.minCommonStocks() + " expected");
        }

        progress.accept(common.size() + " common stocks; loading their daily bars.");
        List<ScanCandidate> measured = measureAll(rule, common, from, today, session);
        List<ScanCandidate> passed = measured.stream().filter(c -> c.stage() == ScanStage.SECTOR).toList();

        progress.accept(passed.size() + " passed price, turnover, ATR and size; loading their sectors (up to "
                + (long) Math.ceil(passed.size() * SECONDS_PER_PROFILE / 60) + " min).");
        Map<String, CompanyProfile> companies = profiles.of(passed.stream().map(ScanCandidate::symbol).toList());

        List<ScanCandidate> candidates = new ArrayList<>(rule.select(passed, companies));
        measured.stream().filter(c -> c.stage() != ScanStage.SECTOR)
                .sorted(Comparator.comparing(ScanCandidate::symbol)).forEach(candidates::add);
        return new ScanRun.Result(session, account.totalKzt(), account.oneRKzt(), account.usdKzt(), spyClose,
                tradable.size(), excluded, List.copyOf(candidates));
    }

    private BigDecimal benchmarkClose(LocalDate from, LocalDate today, LocalDate session) {
        List<DailyBar> bars = market.bars(List.of(BENCHMARK), from, today).bars().getOrDefault(BENCHMARK, List.of());
        if (bars.isEmpty() || !bars.get(bars.size() - 1).date().equals(session)) {
            throw new SourceFailureException("alpaca", "the newest " + BENCHMARK + " bar is "
                    + (bars.isEmpty() ? "missing" : "of " + bars.get(bars.size() - 1).date())
                    + ", the last completed session is " + session);
        }
        return bars.get(bars.size() - 1).close();
    }

    /** Batch by batch, so the bars of the whole market are never in memory together. */
    private List<ScanCandidate> measureAll(MarketScanRule rule, Map<String, ListedSecurity> common, LocalDate from,
                                           LocalDate today, LocalDate session) {
        List<String> symbols = List.copyOf(common.keySet());
        List<ScanCandidate> measured = new ArrayList<>(symbols.size());
        int returned = 0;
        int fresh = 0;
        for (int i = 0; i < symbols.size(); i += AlpacaBarsQuery.MAX_SYMBOLS) {
            List<String> chunk = symbols.subList(i, Math.min(symbols.size(), i + AlpacaBarsQuery.MAX_SYMBOLS));
            ScanMarketData.Batch batch = market.bars(chunk, from, today);
            for (String symbol : chunk) {
                ListedSecurity security = common.get(symbol);
                String refused = batch.refused().get(symbol);
                if (refused != null) {
                    returned++;
                    measured.add(MarketScanRule.withoutBars(security, symbol, refused));
                    continue;
                }
                List<DailyBar> bars = batch.bars().getOrDefault(symbol, List.of());
                if (!bars.isEmpty()) {
                    returned++;
                    if (bars.get(bars.size() - 1).date().equals(session)) {
                        fresh++;
                    }
                }
                measured.add(rule.measure(security, symbol, bars, session));
            }
        }
        requireShare(returned, symbols.size(), props.minReturnedShare(), "came back with daily bars");
        requireShare(fresh, symbols.size(), props.minFreshShare(), "have a bar of the last session (" + session + ")");
        return measured;
    }

    private static void requireShare(int count, int requested, BigDecimal minShare, String what) {
        if (BigDecimal.valueOf(count).compareTo(minShare.multiply(BigDecimal.valueOf(requested))) < 0) {
            throw new SourceFailureException("alpaca", "partial data: only " + count + " of " + requested + " symbols "
                    + what + ", at least " + minShare.movePointRight(2).stripTrailingZeros().toPlainString()
                    + " % needed");
        }
    }

    /** For the operator: a source's own words, otherwise only the class name (a message may carry SQL or a URL). */
    static String reason(RuntimeException e) {
        if (e instanceof SourceFailureException) {
            return e.getMessage();
        }
        if (e instanceof RestClientException) {
            return "a request failed: " + e.getMessage();
        }
        return "internal error (" + e.getClass().getSimpleName() + "); see the log";
    }
}
