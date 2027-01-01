package io.github.signalbot.scan;

import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.scan.CompanyProfile;
import io.github.signalbot.application.scan.ListedSecurity;
import io.github.signalbot.application.scan.ListingClass;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.application.scan.ScanStage;
import io.github.signalbot.config.FxConverter;
import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.config.ScanProperties;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.FeeModel;
import io.github.signalbot.persistence.ScanStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** D-017: the run around the rule: complete data or no shortlist, one scan at a time, every end recorded. */
class MarketScanTest {

    private static final LocalDate SESSION = LocalDate.of(2026, 12, 24);
    /** Saturday 10:00 Almaty is exactly midnight in New York in winter: Friday's session must count as over. */
    private static final Instant SATURDAY = Instant.parse("2026-12-26T05:00:00Z");

    private final ScanMarketData market = mock(ScanMarketData.class);
    private final NasdaqSymbolFile symbolFile = mock(NasdaqSymbolFile.class);
    private final CompanyProfiles profiles = mock(CompanyProfiles.class);
    private final ScanStore store = mock(ScanStore.class);
    private final Map<String, ListedSecurity> listings = new HashMap<>();
    private final Map<String, List<DailyBar>> bars = new HashMap<>();
    private final List<String> progress = new ArrayList<>();
    private MarketScan scan;

    @BeforeEach
    void setUp() {
        ScanProperties props = new ScanProperties(new BigDecimal("300000000"), BigDecimal.TEN, new BigDecimal("2"),
                new BigDecimal("4"), 3, new BigDecimal("0.90"), new BigDecimal("0.80"), 1, 5, 90,
                URI.create("https://symbols.test/file.txt"));
        FxConverter fx = new FxConverter(new FxProperties(new BigDecimal("500"), new BigDecimal("550")));
        FeeModel fees = new FeeModel(fx, new PaperWalletProperties(new BigDecimal("1000000"), new BigDecimal("0.001"),
                new BigDecimal("0.005"), BigDecimal.ONE, new BigDecimal("0.10"), 60));
        scan = new MarketScan(market, symbolFile, profiles,
                () -> new Portfolio(List.of(), new BigDecimal("1000000"), Map.of(), SATURDAY), fx, fees,
                RiskLimits.defaults(), props, store, Clock.fixed(SATURDAY, ZoneOffset.UTC));

        when(market.lastCompletedSession(LocalDate.of(2026, 12, 26))).thenReturn(SESSION);
        when(symbolFile.securities()).thenReturn(listings);
        when(market.bars(anyList(), any(), any())).thenAnswer(call -> {
            Map<String, List<DailyBar>> batch = new HashMap<>();
            for (String symbol : call.<List<String>>getArgument(0)) {
                if (bars.containsKey(symbol)) {
                    batch.put(symbol, bars.get(symbol));
                }
            }
            return new ScanMarketData.Batch(batch, Map.of());
        });
        bars.put("SPY", series("690", "10", SESSION));
        for (int i = 0; i < 10; i++) {
            common("S" + i);
        }
        listings.put("SPY", new ListedSecurity("SPY", "SPDR S&P 500", true, false, ""));
        listings.put("ADR", new ListedSecurity("ADR", "Some American Depositary Shares", false, false, ""));
        when(market.tradableSymbols()).thenAnswer(call -> {
            TreeSet<String> symbols = new TreeSet<>(listings.keySet());
            symbols.add("GHOST");
            return symbols;
        });
        when(profiles.of(anyCollection())).thenAnswer(call -> {
            Map<String, CompanyProfile> result = new HashMap<>();
            call.<java.util.Collection<String>>getArgument(0)
                    .forEach(s -> result.put(s, new CompanyProfile(s, s + " Inc", "Energy", "US")));
            return result;
        });
    }

    private void common(String symbol) {
        listings.put(symbol, new ListedSecurity(symbol, symbol + " Inc. Common Stock", false, false, "N"));
        bars.put(symbol, series("100", "3", SESSION));
    }

    private static List<DailyBar> series(String close, String range, LocalDate last) {
        BigDecimal c = new BigDecimal(close);
        BigDecimal half = new BigDecimal(range).divide(BigDecimal.TWO);
        List<DailyBar> result = new ArrayList<>();
        for (int i = 29; i >= 0; i--) {
            result.add(new DailyBar(last.minusDays(i), c, c.add(half), c.subtract(half), c, 4_000_000));
        }
        return result;
    }

    private ScanRun run() {
        return scan.run(ScanTrigger.MANUAL, progress::add);
    }

    private void assertFailed(String reasonPart) {
        ScanRun run = run();
        assertThat(run.status()).isEqualTo(ScanStatus.FAILED);
        assertThat(run.reason()).contains(reasonPart);
        assertThat(run.shortlist()).isEmpty();
        verify(store).finish(run);
    }

    @Test
    void aCompleteScanIsRecordedWithItsShortlistCountsAndInputs() {
        ScanRun run = run();

        assertThat(run.status()).isEqualTo(ScanStatus.DONE);
        assertThat(run.shortlist()).extracting(ScanCandidate::symbol).containsExactly("S0", "S1", "S2");
        ScanRun.Result result = run.result();
        assertThat(result.session()).isEqualTo(SESSION);
        assertThat(result.spyClose()).isEqualByComparingTo("690");
        assertThat(result.oneRKzt()).isEqualByComparingTo("10000");
        assertThat(result.listed()).isEqualTo(13);
        assertThat(result.excluded()).containsOnly(Map.entry(ListingClass.ETF, 1),
                Map.entry(ListingClass.DEPOSITARY_RECEIPT, 1), Map.entry(ListingClass.NOT_IN_SYMBOL_FILE, 1));
        assertThat(result.counts()).containsEntry(ScanStage.LISTING, 3).containsEntry(ScanStage.TOP_OF_SECTOR, 7)
                .containsEntry(ScanStage.SHORTLISTED, 3).containsEntry(ScanStage.PRICE, 0);
        assertThat(progress).hasSize(2);
        verify(store).finish(run);
    }

    @Test
    void onlyStocksThatPassedThePriceFiltersCostAProfileCall() {
        bars.put("S0", series("5", "0.15", SESSION));

        run();

        verify(profiles).of(argThat(symbols -> symbols.size() == 9 && !symbols.contains("S0")));
    }

    @Test
    void oneSymbolWithoutBarsIsRecordedAndTheScanGoesOn() {
        bars.remove("S9");

        ScanRun run = run();

        assertThat(run.status()).isEqualTo(ScanStatus.DONE);
        assertThat(run.result().candidates()).filteredOn(c -> c.symbol().equals("S9")).singleElement()
                .satisfies(c -> assertThat(c.stage()).isEqualTo(ScanStage.BARS));
    }

    @Test
    void tooFewSymbolsWithBarsFail() {
        bars.remove("S8");
        bars.remove("S9");

        assertFailed("partial data: only 8 of 10 symbols came back with daily bars, at least 90 % needed");
        verify(profiles, never()).of(anyCollection());
    }

    @Test
    void tooFewSymbolsWithTheLastSessionFail() {
        for (String symbol : List.of("S7", "S8", "S9")) {
            bars.put(symbol, series("100", "3", SESSION.minusDays(1)));
        }

        assertFailed("only 7 of 10 symbols have a bar of the last session (2026-12-24), at least 80 % needed");
    }

    @Test
    void barsThatEndBeforeTheLastSessionFail() {
        bars.put("SPY", series("690", "10", SESSION.minusDays(1)));

        assertFailed("the newest SPY bar is of 2026-12-23, the last completed session is 2026-12-24");
    }

    @Test
    void aBrokenSymbolFileOrAnImplausibleListFails() {
        when(symbolFile.securities()).thenThrow(new SourceFailureException("nasdaq symbol file", "cut short"));
        assertFailed("nasdaq symbol file: cut short");
    }

    @Test
    void tooFewCommonStocksFail() {
        listings.keySet().removeIf(s -> s.startsWith("S") && s.compareTo("S4") >= 0 && !s.equals("SPY"));

        assertFailed("only 4 common stocks");
    }

    @Test
    void aFailureToStoreTheResultIsAFailedScanAndSaysNoSql() {
        doThrow(new DataAccessResourceFailureException("INSERT INTO secret")).when(store)
                .finish(argThat(r -> r != null && r.status() == ScanStatus.DONE));

        ScanRun run = run();

        assertThat(run.status()).isEqualTo(ScanStatus.FAILED);
        assertThat(run.reason()).isEqualTo("internal error (DataAccessResourceFailureException); see the log");
    }

    @Test
    void aSecondScanIsRefusedWhileOneRunsAndPossibleAfterwards() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<ScanRun> first = new AtomicReference<>();
        when(symbolFile.securities()).thenAnswer(call -> {
            inside.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return listings;
        });
        Thread thread = new Thread(() -> first.set(scan.run(ScanTrigger.CRON, line -> { })));
        thread.start();
        assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(this::run).isInstanceOf(MarketScan.AlreadyRunningException.class);

        release.countDown();
        thread.join(10_000);
        assertThat(first.get().status()).isEqualTo(ScanStatus.DONE);
        assertThat(run().status()).isEqualTo(ScanStatus.DONE);
    }
}
