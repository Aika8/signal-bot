package io.github.signalbot.scan;

import io.github.signalbot.application.scan.PickAnswer;
import io.github.signalbot.application.scan.PickRules;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.application.scan.ScanStage;
import io.github.signalbot.application.scan.Sector;
import io.github.signalbot.config.WatchlistProperties;
import io.github.signalbot.decision.ClaudeAnswerException;
import io.github.signalbot.decision.ClaudeBudgetExceededException;
import io.github.signalbot.decision.ClaudeRequest;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.persistence.PickStore;
import io.github.signalbot.persistence.PickStore.NewPick;
import io.github.signalbot.persistence.PickStore.Proposal;
import io.github.signalbot.persistence.PickStore.Role;
import io.github.signalbot.persistence.PositionStore;
import io.github.signalbot.persistence.WatchlistStore;
import io.github.signalbot.persistence.WatchlistStore.WatchedSymbol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Claude's review of a finished scan (D-018): news and earnings of each shortlisted stock, one question, at most one
 * correction, then {@link PickRules}. A valid answer is stored whole (proposed, rejected, control group) and shown to
 * the operator; the watchlist changes only through {@link WatchlistDecisions}. Runs on the scan's thread.
 */
public class PickReview {

    static final int HEADLINES = 5;
    static final Duration NEWS_WINDOW = Duration.ofDays(7);
    static final int EARNINGS_DAYS = 30;
    /** Output tokens of one answer, thinking included. */
    static final long MAX_TOKENS = 12_000;
    /** With more stocks than this missing news or earnings the review would be a guess. */
    static final int MAX_INCOMPLETE = 3;

    private static final Logger LOG = LoggerFactory.getLogger(PickReview.class);

    /** Shows proposals to the operator with the buttons to answer them. */
    public interface Prompter {

        void ask(List<Proposal> proposals, boolean firstList);
    }

    private final Function<ClaudeRequest, String> claude;
    private final FinnhubDossierClient finnhub;
    private final PickStore picks;
    private final WatchlistStore watchlist;
    private final PositionStore positions;
    private final Prompter prompter;
    private final Clock clock;
    private final WatchlistProperties configured;

    public PickReview(Function<ClaudeRequest, String> claude, FinnhubDossierClient finnhub, PickStore picks,
                      WatchlistStore watchlist, PositionStore positions, Prompter prompter, Clock clock) {
        this(claude, finnhub, picks, watchlist, positions, prompter, clock, new WatchlistProperties(List.of()));
    }

    /**
     * @param claude     {@code null} when Claude is off: the shortlist is then not reviewed
     * @param configured the list of the environment; while it is set an approved list has no effect, so no review is
     *                   paid for
     */
    public PickReview(Function<ClaudeRequest, String> claude, FinnhubDossierClient finnhub, PickStore picks,
                      WatchlistStore watchlist, PositionStore positions, Prompter prompter, Clock clock,
                      WatchlistProperties configured) {
        this.configured = configured;
        this.claude = claude;
        this.finnhub = finnhub;
        this.picks = picks;
        this.watchlist = watchlist;
        this.positions = positions;
        this.prompter = prompter;
        this.clock = clock;
    }

    /** Reviews a scan that is {@link ScanStatus#DONE}; a failure is thrown and leaves the watchlist as it is. */
    public void review(ScanRun run, Consumer<String> messages) {
        if (claude == null) {
            messages.accept("The shortlist was not reviewed: Claude is off (CLAUDE_ENABLED=false).");
            return;
        }
        if (!configured.symbols().isEmpty()) {
            messages.accept("The shortlist was not reviewed: WATCHLIST is set in the environment and overrides any "
                    + "approved list. Make it empty, restart and send /scan again.");
            return;
        }
        if (run.shortlist().isEmpty()) {
            messages.accept("The shortlist is empty, so there is nothing to review.");
            return;
        }
        List<WatchedSymbol> watchedNow = watchlist.active();
        Map<String, Sector> watched = new LinkedHashMap<>();
        watchedNow.forEach(w -> watched.put(w.symbol(), Sector.valueOf(w.sector())));
        Set<String> held = positions.findAll().stream().filter(p -> p.quantity().signum() > 0)
                .map(PositionStore.PaperPositionRow::secCode).collect(Collectors.toSet());
        Map<String, Sector> shortlist = new LinkedHashMap<>();
        run.shortlist().forEach(c -> shortlist.put(c.symbol(), c.sector()));

        List<Dossier> watchedDossiers = watchedNow.stream().map(w -> dossier(w, run)).toList();
        List<Dossier> shortlisted = run.shortlist().stream().filter(c -> !watched.containsKey(c.symbol()))
                .map(c -> dossier(c, c.company(), c.sector(), null)).toList();
        requireComplete(watchedDossiers, shortlisted);

        PickAnswer answer = ask(run, watchedDossiers, held, shortlisted, shortlist, watched);
        List<Proposal> proposals = picks.save(run.key(), rows(run, answer, watched), clock.instant());
        LOG.info("Review of {}: proposed {}", run.key(), proposals.stream().map(Proposal::symbol).toList());
        if (proposals.isEmpty()) {
            messages.accept("Weekly review: no change to the watchlist is proposed.");
        } else {
            prompter.ask(proposals, watched.isEmpty());
        }
    }

    private PickAnswer ask(ScanRun run, List<Dossier> watchedDossiers, Set<String> held, List<Dossier> shortlisted,
                           Map<String, Sector> shortlist, Map<String, Sector> watched) {
        String system = PickPrompt.system(watched.isEmpty(), PickRules.firstListSize(shortlist));
        String user = PickPrompt.user(run.result().session(), watchedDossiers, held, shortlisted);
        List<String> problems = List.of();
        for (int attempt = 0; attempt < 2; attempt++) {
            String text = call(run.key(), system, attempt == 0 ? user : PickPrompt.correction(user, problems));
            try {
                PickAnswer answer = PickAnswerParser.parse(text);
                problems = PickRules.problems(answer, shortlist, watched, held);
                if (problems.isEmpty()) {
                    return answer;
                }
            } catch (PickAnswerParser.UnreadableAnswerException e) {
                problems = List.of(e.getMessage());
            }
            LOG.warn("Review of {}: answer {} refused: {}", run.key(), attempt + 1, problems);
        }
        throw new SourceFailureException("claude", "two answers broke the rules: " + String.join("; ", problems));
    }

    private String call(String key, String system, String user) {
        try {
            return claude.apply(ClaudeRequest.scan(key, null, system, user, MAX_TOKENS));
        } catch (ClaudeBudgetExceededException | ClaudeAnswerException e) {
            throw new SourceFailureException("claude", e.getMessage(), e);
        }
    }

    private Dossier dossier(WatchedSymbol w, ScanRun run) {
        ScanCandidate c = run.result().candidates().stream().filter(o -> o.symbol().equals(w.symbol())).findFirst()
                .orElse(null);
        String note = c == null ? "not among the common stocks of this scan"
                : c.shortlisted() ? "on the shortlist too" : "not on the shortlist: " + c.reason();
        return dossier(c != null ? c : new ScanCandidate(w.symbol(), w.company(), "", null, null, null, null, null,
                null, null, ScanStage.LISTING, ""),
                w.company(), Sector.valueOf(w.sector()), note);
    }

    private Dossier dossier(ScanCandidate c, String company, Sector sector, String note) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        return new Dossier(c.symbol(), company, sector, c.close(), c.atrPct(), c.turnoverUsd(), note,
                orMissing(c.symbol(), () -> finnhub.news(c.symbol(), now.minus(NEWS_WINDOW), now, HEADLINES)),
                orMissing(c.symbol(), () -> finnhub.earnings(c.symbol(), today.minusDays(EARNINGS_DAYS),
                        today.plusDays(EARNINGS_DAYS))));
    }

    /** {@code null} when the source failed, so that it is never read as "none" (D-001). */
    private static <T> T orMissing(String symbol, Supplier<T> source) {
        try {
            return source.get();
        } catch (RuntimeException e) {
            LOG.warn("Review data of {} not available: {}", symbol, e.toString());
            return null;
        }
    }

    private static void requireComplete(List<Dossier> watched, List<Dossier> shortlisted) {
        List<String> incomplete = new ArrayList<>();
        watched.stream().filter(Dossier::incomplete).forEach(d -> incomplete.add(d.symbol()));
        shortlisted.stream().filter(Dossier::incomplete).forEach(d -> incomplete.add(d.symbol()));
        if (incomplete.size() > MAX_INCOMPLETE) {
            throw new SourceFailureException("finnhub", "news or earnings of " + incomplete.size() + " stocks could not"
                    + " be read (" + String.join(", ", incomplete) + "), so Claude was not asked");
        }
    }

    private List<NewPick> rows(ScanRun run, PickAnswer answer, Map<String, Sector> watched) {
        Map<String, PickAnswer.Pick> picked = new HashMap<>();
        answer.picks().forEach(p -> picked.put(p.symbol(), p));
        Map<String, String> rejected = new HashMap<>();
        answer.rejected().forEach(r -> rejected.putIfAbsent(r.symbol(), r.reason()));
        Map<String, ScanCandidate> bySymbol = new LinkedHashMap<>();
        run.shortlist().forEach(c -> bySymbol.put(c.symbol(), c));

        List<NewPick> rows = new ArrayList<>();
        for (PickAnswer.Pick p : answer.picks()) {
            ScanCandidate c = bySymbol.get(p.symbol());
            rows.add(new NewPick(p.symbol(), Role.PROPOSED, c.company(), c.sector().name(), p.reason(), p.risk(),
                    p.replaces()));
        }
        for (ScanCandidate c : bySymbol.values()) {
            if (!picked.containsKey(c.symbol()) && !watched.containsKey(c.symbol())) {
                String reason = rejected.getOrDefault(c.symbol(), "");
                rows.add(new NewPick(c.symbol(), Role.REJECTED, c.company(), c.sector().name(),
                        reason.isBlank() ? "no reason given" : reason, null, null));
            }
        }
        for (String symbol : PickRules.control(bySymbol.keySet(), run.key().hashCode())) {
            ScanCandidate c = bySymbol.get(symbol);
            rows.add(new NewPick(symbol, Role.CONTROL, c.company(), c.sector().name(), "drawn at random", null, null));
        }
        return rows;
    }
}
