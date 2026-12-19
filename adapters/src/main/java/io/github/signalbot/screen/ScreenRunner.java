package io.github.signalbot.screen;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.signalbot.application.screen.ScreenRule;
import io.github.signalbot.config.FinnhubProperties;
import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.model.EarningsEvent;
import io.github.signalbot.market.AlpacaBarsMapper;
import io.github.signalbot.market.AlpacaBarsQuery;
import io.github.signalbot.market.AlpacaSnapshotMapper;
import io.github.signalbot.news.FinnhubEarningsMapper;
import io.github.signalbot.screen.backtest.Commands;
import io.github.signalbot.screen.backtest.HistoryLoader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/**
 * The {@code screen} CLI. Its arguments go to {@link Commands}: no command runs the one-off screener (loads metrics
 * per symbol sequentially and prints a PASS/FAIL table), {@code history-load} runs the {@link HistoryLoader}, an
 * unknown command prints the usage and the exit code becomes non-zero ({@link ExitCodeGenerator}).
 */
@Component
public class ScreenRunner implements CommandLineRunner, ExitCodeGenerator {

    /** Completed daily bars per symbol: the screen rule's own count (D-010 §7), never a second number. */
    static final int BARS = ScreenRule.BARS;

    private record Row(String symbol, BigDecimal price, BigDecimal adv, BigDecimal atr, String earnings, boolean pass) {
    }

    private final RestClient alpaca;
    private final RestClient finnhub;
    private final FinnhubProperties finnhubProps;
    private final ScreenProperties screen;
    private final Clock clock;
    private final AlpacaSnapshotMapper snapshotMapper = new AlpacaSnapshotMapper();
    private final AlpacaBarsMapper barsMapper = new AlpacaBarsMapper();
    private final FinnhubEarningsMapper earningsMapper = new FinnhubEarningsMapper();
    private final Supplier<HistoryLoader.Summary> historyLoad;
    private int exitCode = Commands.OK;

    @Autowired
    public ScreenRunner(RestClient alpacaDataRestClient, RestClient finnhubRestClient,
                        FinnhubProperties finnhubProps, ScreenProperties screen, HistoryLoader historyLoader) {
        this(alpacaDataRestClient, finnhubRestClient, finnhubProps, screen, Clock.systemUTC(), historyLoader::load);
    }

    /** The screener alone: {@code history-load} fails, since no loader is wired. */
    public ScreenRunner(RestClient alpacaDataRestClient, RestClient finnhubRestClient,
                        FinnhubProperties finnhubProps, ScreenProperties screen) {
        this(alpacaDataRestClient, finnhubRestClient, finnhubProps, screen, Clock.systemUTC());
    }

    ScreenRunner(RestClient alpacaDataRestClient, RestClient finnhubRestClient,
                 FinnhubProperties finnhubProps, ScreenProperties screen, Clock clock) {
        this(alpacaDataRestClient, finnhubRestClient, finnhubProps, screen, clock, () -> {
            throw new IllegalStateException("no HistoryLoader is wired into this ScreenRunner");
        });
    }

    ScreenRunner(RestClient alpacaDataRestClient, RestClient finnhubRestClient,
                 FinnhubProperties finnhubProps, ScreenProperties screen, Clock clock,
                 Supplier<HistoryLoader.Summary> historyLoad) {
        this.clock = clock;
        this.alpaca = alpacaDataRestClient;
        this.finnhub = finnhubRestClient;
        this.finnhubProps = finnhubProps;
        this.screen = screen;
        this.historyLoad = historyLoad;
    }

    /** Passes the arguments to {@link Commands}; the exit code is kept for {@link #getExitCode()}. */
    @Override
    public void run(String... args) throws Exception {
        exitCode = Commands.dispatch(args, new Commands.Actions() {
            @Override
            public void screen() throws Exception {
                screenAll();
            }

            @Override
            public HistoryLoader.Summary historyLoad() {
                return historyLoad.get();
            }
        }, System.out, System.err);
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    /** Today's screener: one row per candidate, sorted by ATR%, then the PASS count. */
    private void screenAll() throws Exception {
        List<Row> rows = new ArrayList<>();
        for (String symbol : screen.candidates()) {
            try {
                BigDecimal last = lastPrice(symbol);
                List<DailyBar> bars = dailyBars(symbol);
                BigDecimal adv = ScreenMetrics.advMillions(bars.stream().map(ScreenRunner::toBar).toList());
                BigDecimal atr = ScreenMetrics.atrPercent(bars, last);
                boolean pass = ScreenMetrics.pass(last, adv, atr, screen.maxPrice());
                rows.add(new Row(symbol, last, adv, atr, nextEarnings(symbol), pass));
            } catch (Exception e) {
                System.out.printf("%-6s ERROR %s%n", symbol, e.getMessage());
            }
            Thread.sleep(1100);   // sequential; keeps Finnhub under 60 req/min
        }
        rows.sort(Comparator.comparing(Row::atr).reversed());
        System.out.printf("%-6s %10s %8s %7s %12s %s%n", "SYMBOL", "PRICE", "ADV(M)", "ATR%", "EARNINGS", "RESULT");
        long passes = 0;
        for (Row r : rows) {
            System.out.printf("%-6s %10s %8s %7s %12s %s%n", r.symbol(), r.price().toPlainString(),
                    r.adv().toPlainString(), r.atr().toPlainString(), r.earnings(), r.pass() ? "PASS" : "FAIL");
            if (r.pass()) {
                passes++;
            }
        }
        System.out.println("PASS: " + passes);
    }

    private BigDecimal lastPrice(String symbol) {
        JsonNode node = alpaca.get().uri("/v2/stocks/{s}/snapshot", symbol).retrieve().body(JsonNode.class);
        return snapshotMapper.toSnapshot(symbol, node).last();
    }

    /**
     * The last {@link #BARS} completed daily bars, oldest first, asked for as {@link AlpacaBarsQuery} builds it;
     * today's (New York) unfinished bar is dropped. A missing or malformed field throws (D-001), never 0.
     */
    List<DailyBar> dailyBars(String symbol) {
        AlpacaBarsQuery query = AlpacaBarsQuery.of(symbol, BARS, clock);
        JsonNode node = alpaca.get().uri(query::uri).retrieve().body(JsonNode.class);
        return barsMapper.completedBars(symbol, node, query.today(), BARS);
    }

    private static Bar toBar(DailyBar bar) {
        return new Bar(bar.high(), bar.low(), bar.close(), bar.volume());
    }

    /**
     * The next earnings date within 30 days, or {@code "-"}. The window starts at today's New York date, the same
     * date {@link AlpacaBarsQuery} uses, so an event dated today (New York) is not missed after UTC midnight.
     */
    String nextEarnings(String symbol) {
        LocalDate today = LocalDate.now(clock.withZone(AlpacaBarsQuery.NEW_YORK));
        LocalDate to = today.plusDays(30);
        JsonNode node = finnhub.get()
                .uri(b -> b.path("/calendar/earnings").queryParam("symbol", symbol)
                        .queryParam("from", today).queryParam("to", to)
                        .queryParam("token", finnhubProps.token()).build())
                .retrieve().body(JsonNode.class);
        return earningsMapper.toEvents(symbol, node).stream()
                .map(EarningsEvent::date)
                .filter(d -> !d.isBefore(today) && !d.isAfter(to))
                .sorted()
                .findFirst()
                .map(LocalDate::toString)
                .orElse("-");
    }
}
