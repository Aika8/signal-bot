package io.github.signalbot.application.scan;

import io.github.signalbot.application.backtest.LiquidityFilter;
import io.github.signalbot.application.risk.AtrWindow;
import io.github.signalbot.application.risk.BuySizing;
import io.github.signalbot.application.risk.FeeFunction;
import io.github.signalbot.application.risk.PositionSizer;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.application.risk.SizeDecision;
import io.github.signalbot.application.risk.StopDecision;
import io.github.signalbot.application.risk.StopPolicy;
import io.github.signalbot.application.screen.ScreenRule;
import io.github.signalbot.domain.model.DailyBar;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The market scan's rule (D-017). Pure and deterministic: no I/O, no clock, ties broken by symbol.
 *
 * <p>Order: enough bars and a fresh last bar → price → turnover → ATR% → one share fits 1R ({@link #measure}), then
 * sector known → one listing per company → the top of each sector by turnover ({@link #select}). The listing filter
 * before them is {@link ListingClassifier}. Nothing here looks at how much a price has grown.
 *
 * <p>The numbers come from the live rules, never from copies: ATR over {@link AtrWindow}, ATR% from
 * {@link ScreenRule}, the 2 × ATR stop from {@link StopPolicy}, the size from {@link BuySizing} with the live risk
 * limits. The whole wallet value counts as free cash, since the shortlist outlives today's positions.
 */
public final class MarketScanRule {

    /** Sessions of the average turnover: the same window as the backtest's liquidity filter. */
    public static final int TURNOVER_SESSIONS = LiquidityFilter.ADV_SESSIONS;
    /** Fewest daily bars: the live ATR window, so the scan's ATR is the ATR a BUY would get. */
    public static final int MIN_BARS = AtrWindow.BARS;

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    /**
     * The money the size is computed from.
     *
     * @param totalKzt total value of the wallet, KZT, positive
     * @param usdKzt   KZT per USD, positive
     * @param risk     the live risk limits (1R, concentration)
     * @param fees     one leg's fee in KZT, the live fee rule
     */
    public record Account(BigDecimal totalKzt, BigDecimal usdKzt, RiskLimits risk, FeeFunction fees) {

        public Account {
            if (totalKzt == null || totalKzt.signum() <= 0) {
                throw new IllegalArgumentException("wallet total must be > 0, was " + totalKzt);
            }
            if (usdKzt == null || usdKzt.signum() <= 0) {
                throw new IllegalArgumentException("USD/KZT must be > 0, was " + usdKzt);
            }
            Objects.requireNonNull(risk, "risk");
            Objects.requireNonNull(fees, "fees");
        }

        /** 1R in KZT. */
        public BigDecimal oneRKzt() {
            return totalKzt.multiply(risk.riskPerTradePct());
        }
    }

    private final ScanLimits limits;
    private final Account account;
    private final BuySizing sizing;

    public MarketScanRule(ScanLimits limits, Account account) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.account = Objects.requireNonNull(account, "account");
        this.sizing = new BuySizing(new PositionSizer(account.risk()));
    }

    /** A symbol whose bars could not be used at all (none returned, or one the source got wrong). */
    public static ScanCandidate withoutBars(ListedSecurity security, String symbol, String reason) {
        return new ScanCandidate(symbol, security.name(), security.financialStatus(), null, null, null, null, null,
                null, null, ScanStage.BARS, reason);
    }

    /**
     * Runs one common stock through the price filters.
     *
     * @param security    the symbol's row in the symbol file
     * @param symbol      the ticker as the market-data source spells it
     * @param bars        completed split-adjusted daily bars, oldest first
     * @param lastSession the last completed trading day; the newest bar must be of that day
     * @return the candidate with the stage it stopped at, or with stage {@link ScanStage#SECTOR} and reason "" when it
     *         passed them all and waits for {@link #select}
     */
    public ScanCandidate measure(ListedSecurity security, String symbol, List<DailyBar> bars, LocalDate lastSession) {
        if (bars.isEmpty()) {
            return withoutBars(security, symbol, "no bars returned");
        }
        if (bars.size() < MIN_BARS) {
            return withoutBars(security, symbol, bars.size() + " daily bars, " + MIN_BARS + " needed");
        }
        DailyBar last = bars.get(bars.size() - 1);
        if (!last.date().equals(lastSession)) {
            return withoutBars(security, symbol, "last bar is of " + last.date() + ", not " + lastSession);
        }
        BigDecimal close = last.close();
        BigDecimal turnoverSum = BigDecimal.ZERO;
        for (DailyBar bar : bars.subList(bars.size() - TURNOVER_SESSIONS, bars.size())) {
            turnoverSum = turnoverSum.add(bar.close().multiply(BigDecimal.valueOf(bar.volume())));
        }
        BigDecimal sessions = BigDecimal.valueOf(TURNOVER_SESSIONS);
        BigDecimal turnover = turnoverSum.divide(sessions, 2, RoundingMode.HALF_UP);
        Measured m = new Measured(security, symbol, close, turnover);
        if (close.compareTo(limits.minPriceUsd()) < 0) {
            return m.stop(ScanStage.PRICE, "price " + plain(close) + " USD < " + plain(limits.minPriceUsd()));
        }
        // average ≥ minimum ⇔ sum ≥ minimum × sessions; exact, no division
        if (turnoverSum.compareTo(limits.minTurnoverUsd().multiply(sessions)) < 0) {
            return m.stop(ScanStage.TURNOVER, "turnover " + millions(turnover) + " M USD a day < "
                    + millions(limits.minTurnoverUsd()) + " M");
        }

        List<DailyBar> window = bars.subList(bars.size() - AtrWindow.BARS, bars.size());
        m.atr = AtrWindow.atr(window).orElseThrow();   // MIN_BARS bars always give one
        m.atrPct = ScreenRule.atrPercent(window);
        if (m.atrPct.compareTo(limits.minAtrPct()) < 0 || m.atrPct.compareTo(limits.maxAtrPct()) > 0) {
            return m.stop(ScanStage.ATR, "ATR " + plain(m.atrPct) + " % is outside " + plain(limits.minAtrPct())
                    + "-" + plain(limits.maxAtrPct()) + " %");
        }

        Optional<StopDecision> stop = StopPolicy.forBuy(close, null, Optional.of(m.atr));
        if (stop.isEmpty()) {
            return m.stop(ScanStage.ONE_SHARE, "no usable stop: it would be at or below zero");
        }
        BigDecimal stopPrice = stop.get().stop();
        SizeDecision size = sizing.size(account.totalKzt(), close, stopPrice, account.usdKzt(), null,
                BigDecimal.ZERO, account.risk().maxSingleSymbolPct(), account.totalKzt(), account.fees());
        m.oneShareRiskKzt = size.riskPerShareKzt()
                .add(account.fees().feeKzt(BigDecimal.ONE, close.multiply(account.usdKzt())).multiply(BigDecimal.TWO))
                .setScale(2, RoundingMode.HALF_UP);
        m.quantity = size.quantity();
        if (size.rejected()) {
            return m.stop(ScanStage.ONE_SHARE, size.rejection() + ": one share risks " + plain(m.oneShareRiskKzt)
                    + " KZT with fees, 1R is " + plain(account.oneRKzt().setScale(2, RoundingMode.HALF_UP)) + " KZT");
        }
        return m.stop(ScanStage.SECTOR, "");
    }

    /**
     * Picks the shortlist among the symbols that passed every price filter.
     *
     * @param passed   candidates {@link #measure} let through
     * @param profiles company profiles by symbol; a symbol without one is rejected
     * @return all of them, largest turnover first, each shortlisted or with its reason
     */
    public List<ScanCandidate> select(Collection<ScanCandidate> passed, Map<String, CompanyProfile> profiles) {
        List<ScanCandidate> ranked = new ArrayList<>(passed);
        ranked.sort(Comparator.comparing(ScanCandidate::turnoverUsd).reversed()
                .thenComparing(ScanCandidate::symbol));
        Map<String, String> firstListing = new HashMap<>();
        Map<Sector, Integer> places = new HashMap<>();
        List<ScanCandidate> result = new ArrayList<>(ranked.size());
        for (ScanCandidate candidate : ranked) {
            CompanyProfile profile = profiles.get(candidate.symbol());
            if (profile == null) {
                result.add(candidate.stoppedAt(ScanStage.SECTOR, "no company profile"));
                continue;
            }
            Optional<Sector> sector = Sector.ofIndustry(profile.industry());
            ScanCandidate named = candidate.withCompany(profile.name(), sector.orElse(null));
            if (sector.isEmpty()) {
                result.add(named.stoppedAt(ScanStage.SECTOR, "unknown sector: "
                        + (profile.industry().isEmpty() ? "(none given)" : profile.industry())));
                continue;
            }
            String first = firstListing.putIfAbsent(companyKey(profile.name()), candidate.symbol());
            if (first != null) {
                result.add(named.stoppedAt(ScanStage.COMPANY, "same company as " + first));
                continue;
            }
            int place = places.merge(sector.get(), 1, Integer::sum);
            result.add(place <= limits.perSector()
                    ? named.stoppedAt(ScanStage.SHORTLISTED, "no. " + place + " by turnover in " + sector.get().label())
                    : named.stoppedAt(ScanStage.TOP_OF_SECTOR, "no. " + place + " by turnover in "
                            + sector.get().label() + ", only the top " + limits.perSector() + " go on"));
        }
        return List.copyOf(result);
    }

    /** One key per company: "Alphabet Inc", "Alphabet Inc." and "Alphabet Inc Class A" are the same. */
    static String companyKey(String name) {
        return name.toLowerCase(Locale.ROOT)
                .replaceAll("\\bclass [a-z]\\b", " ")
                .replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static String millions(BigDecimal usd) {
        // DOWN, so 299,999,999 never reads as the 300 it missed
        return usd.divide(MILLION, 1, RoundingMode.DOWN).toPlainString();
    }

    /** What is known of a symbol so far. */
    private static final class Measured {

        private final ListedSecurity security;
        private final String symbol;
        private final BigDecimal close;
        private final BigDecimal turnover;
        private BigDecimal atr;
        private BigDecimal atrPct;
        private BigDecimal oneShareRiskKzt;
        private Long quantity;

        private Measured(ListedSecurity security, String symbol, BigDecimal close, BigDecimal turnover) {
            this.security = security;
            this.symbol = symbol;
            this.close = close;
            this.turnover = turnover;
        }

        private ScanCandidate stop(ScanStage stage, String reason) {
            return new ScanCandidate(symbol, security.name(), security.financialStatus(), null, close, turnover, atr,
                    atrPct, oneShareRiskKzt, quantity, stage, reason);
        }
    }
}
