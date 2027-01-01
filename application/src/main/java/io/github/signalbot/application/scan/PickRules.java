package io.github.signalbot.application.scan;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * What a proposed watchlist must satisfy (D-018). The model only proposes; this code decides whether the proposal may
 * reach the operator at all. Pure and deterministic.
 */
public final class PickRules {

    /** Stocks on the watchlist. */
    public static final int LIST_SIZE = 10;
    /** Stocks of one sector on the watchlist. */
    public static final int MAX_PER_SECTOR = 2;
    /** Changes one weekly review may propose. */
    public static final int MAX_WEEKLY_CHANGES = 2;

    private PickRules() {
    }

    /** How many stocks the first list must have: {@link #LIST_SIZE}, or fewer when the sectors do not allow it. */
    public static int firstListSize(Map<String, Sector> shortlist) {
        Map<Sector, Integer> perSector = new EnumMap<>(Sector.class);
        shortlist.values().forEach(s -> perSector.merge(s, 1, Integer::sum));
        return Math.min(LIST_SIZE,
                perSector.values().stream().mapToInt(n -> Math.min(n, MAX_PER_SECTOR)).sum());
    }

    /**
     * Checks an answer against the list as it is now; an empty {@code watched} means the first list.
     *
     * @param shortlist the scan's shortlist with sectors
     * @param watched   the approved watchlist with sectors
     * @param held      symbols held now: never replaced
     * @return what is wrong, in words the model can act on; empty when the answer may be used
     */
    public static List<String> problems(PickAnswer answer, Map<String, Sector> shortlist,
                                        Map<String, Sector> watched, Set<String> held) {
        List<String> problems = new ArrayList<>();
        boolean first = watched.isEmpty();
        int size = answer.picks().size();
        if (first && size != firstListSize(shortlist)) {
            problems.add("picks has " + size + " stocks, exactly " + firstListSize(shortlist) + " are needed");
        }
        if (!first && size > MAX_WEEKLY_CHANGES) {
            problems.add("picks has " + size + " stocks, at most " + MAX_WEEKLY_CHANGES + " changes are allowed");
        }
        Map<String, Sector> after = new LinkedHashMap<>(watched);
        Set<String> seen = new HashSet<>();
        for (PickAnswer.Pick pick : answer.picks()) {
            String symbol = pick.symbol();
            if (!shortlist.containsKey(symbol)) {
                problems.add(symbol + " is not on the shortlist");
                continue;
            }
            if (!seen.add(symbol)) {
                problems.add(symbol + " is proposed twice");
                continue;
            }
            if (watched.containsKey(symbol)) {
                problems.add(symbol + " is on the watchlist already");
                continue;
            }
            if (pick.reason().isBlank() || pick.risk().isBlank()) {
                problems.add(symbol + " needs both a reason and a risk");
            }
            String out = pick.replaces();
            if (first && out != null) {
                problems.add(symbol + " replaces " + out + ", but there is no watchlist yet");
            } else if (out != null && held.contains(out)) {
                problems.add(out + " is held and must stay");
            } else if (out != null && (!watched.containsKey(out) || after.remove(out) == null)) {
                problems.add(out + " is not on the watchlist or is replaced twice");
            }
            after.put(symbol, shortlist.get(symbol));
        }
        if (after.size() > LIST_SIZE) {
            problems.add("the watchlist would have " + after.size() + " stocks, at most " + LIST_SIZE
                    + " are allowed: name the stock each pick replaces");
        }
        Map<Sector, List<String>> perSector = new EnumMap<>(Sector.class);
        after.forEach((symbol, sector) -> perSector.computeIfAbsent(sector, s -> new ArrayList<>()).add(symbol));
        perSector.forEach((sector, symbols) -> {
            if (symbols.size() > MAX_PER_SECTOR && symbols.stream().anyMatch(seen::contains)) {
                problems.add(sector.label() + " would have " + symbols.size() + " stocks (" + String.join(", ", symbols)
                        + "), at most " + MAX_PER_SECTOR + " are allowed");
            }
        });
        return List.copyOf(problems);
    }

    /**
     * The control group: up to {@link #LIST_SIZE} stocks drawn at random from the whole shortlist, the picked ones
     * included. If the picks do no better than these, the review adds nothing.
     */
    public static List<String> control(Collection<String> shortlist, long seed) {
        List<String> symbols = new ArrayList<>(shortlist);
        Collections.sort(symbols);
        Collections.shuffle(symbols, new Random(seed));
        List<String> drawn = new ArrayList<>(symbols.subList(0, Math.min(LIST_SIZE, symbols.size())));
        Collections.sort(drawn);
        return List.copyOf(drawn);
    }
}
