package io.github.signalbot.application.scan;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D-018: the model proposes, this rule decides whether the operator sees it at all. */
class PickRulesTest {

    private static final Sector[] SECTORS = Sector.values();

    /** Three stocks in each of the first {@code sectors} sectors: S0A, S0B, S0C, S1A, ... */
    private static Map<String, Sector> shortlist(int sectors) {
        Map<String, Sector> map = new LinkedHashMap<>();
        for (int i = 0; i < sectors; i++) {
            for (String letter : List.of("A", "B", "C")) {
                map.put("S" + i + letter, SECTORS[i]);
            }
        }
        return map;
    }

    private static PickAnswer.Pick pick(String symbol, String replaces) {
        return new PickAnswer.Pick(symbol, replaces, "reason", "risk");
    }

    private static PickAnswer answer(PickAnswer.Pick... picks) {
        return new PickAnswer(List.of(picks), List.of());
    }

    private static PickAnswer first(String... symbols) {
        return new PickAnswer(java.util.Arrays.stream(symbols).map(s -> pick(s, null)).toList(), List.of());
    }

    private static Map<String, Sector> tenWatched() {
        Map<String, Sector> watched = new LinkedHashMap<>();
        for (int i = 0; i < 5; i++) {
            watched.put("W" + i + "A", SECTORS[i]);
            watched.put("W" + i + "B", SECTORS[i]);
        }
        return watched;
    }

    private static List<String> weekly(PickAnswer answer, Set<String> held) {
        return PickRules.problems(answer, shortlist(6), tenWatched(), held);
    }

    @Test
    void tenStocksWithTwoPerSectorAreAFirstList() {
        PickAnswer ten = first("S0A", "S0B", "S1A", "S1B", "S2A", "S2B", "S3A", "S3B", "S4A", "S4C");

        assertEquals(List.of(), PickRules.problems(ten, shortlist(6), Map.of(), Set.of()));
    }

    @Test
    void aThirdStockOfASectorIsRefusedByName() {
        PickAnswer bad = first("S0A", "S0B", "S0C", "S1B", "S2A", "S2B", "S3A", "S3B", "S4A", "S4C");

        List<String> problems = PickRules.problems(bad, shortlist(6), Map.of(), Set.of());

        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("S0A, S0B, S0C"), problems.get(0));
    }

    @Test
    void nineStocksOrAStrangerOrADuplicateAreRefused() {
        assertTrue(PickRules.problems(first("S0A"), shortlist(6), Map.of(), Set.of()).get(0).contains("exactly 10"));
        PickAnswer stranger = first("TSLA", "S0B", "S1A", "S1B", "S2A", "S2B", "S3A", "S3B", "S4A", "S4C");
        assertEquals(List.of("TSLA is not on the shortlist"),
                PickRules.problems(stranger, shortlist(6), Map.of(), Set.of()));
        PickAnswer twice = first("S0A", "S0A", "S1A", "S1B", "S2A", "S2B", "S3A", "S3B", "S4A", "S4C");
        assertEquals(List.of("S0A is proposed twice"), PickRules.problems(twice, shortlist(6), Map.of(), Set.of()));
    }

    @Test
    void fewSectorsMakeTheFirstListShorter() {
        assertEquals(6, PickRules.firstListSize(shortlist(3)));
        assertEquals(10, PickRules.firstListSize(shortlist(11)));
    }

    @Test
    void aMissingReasonOrRiskIsRefused() {
        PickAnswer noRisk = answer(new PickAnswer.Pick("S5A", "W0A", "reason", " "));

        assertEquals(List.of("S5A needs both a reason and a risk"), weekly(noRisk, Set.of()));
    }

    @Test
    void aWeeklyReviewMayProposeNothingOrUpToTwoChanges() {
        assertEquals(List.of(), weekly(answer(), Set.of()));
        assertEquals(List.of(), weekly(answer(pick("S5A", "W0A"), pick("S5B", "W1A")), Set.of()));
        assertTrue(weekly(answer(pick("S5A", "W0A"), pick("S5B", "W1A"), pick("S0A", "W0B")), Set.of()).get(0)
                .contains("at most 2 changes"));
    }

    @Test
    void aHeldStockIsNeverReplaced() {
        assertTrue(weekly(answer(pick("S5A", "W0A")), Set.of("W0A")).contains("W0A is held and must stay"));
    }

    @Test
    void aChangeNamesAWatchedStockWhenTheListIsFull() {
        assertTrue(weekly(answer(pick("S5A", null)), Set.of()).get(0).contains("11 stocks"));
        assertTrue(weekly(answer(pick("S5A", "NOPE")), Set.of()).get(0).contains("NOPE is not on the watchlist"));
        assertTrue(weekly(answer(pick("S5A", "W0A"), pick("S5B", "W0A")), Set.of()).get(0)
                .contains("replaced twice"));
    }

    @Test
    void aStockProposedInTheSameAnswerCannotBeReplaced() {
        assertTrue(weekly(answer(pick("S5A", "W0A"), pick("S5B", "S5A")), Set.of()).get(0)
                .contains("S5A is not on the watchlist"));
    }

    @Test
    void theSectorLimitCountsTheListAfterTheChange() {
        assertEquals(1, weekly(answer(pick("S0A", "W1A")), Set.of()).size());
        assertEquals(List.of(), weekly(answer(pick("S0A", "W0A")), Set.of()));
    }

    @Test
    void aSmallerListIsFilledWithoutReplacing() {
        Map<String, Sector> eight = tenWatched();
        eight.remove("W0A");
        eight.remove("W1A");

        assertEquals(List.of(), PickRules.problems(answer(pick("S5A", null), pick("S0A", null)), shortlist(6), eight,
                Set.of()));
    }

    @Test
    void theControlGroupIsTenOfTheShortlistAndTheSameForTheSameSeed() {
        List<String> drawn = PickRules.control(shortlist(6).keySet(), 7);

        assertEquals(10, Set.copyOf(drawn).size());
        assertTrue(shortlist(6).keySet().containsAll(drawn));
        assertEquals(drawn, PickRules.control(shortlist(6).keySet().stream().sorted().toList(), 7));
        assertTrue(!drawn.equals(PickRules.control(shortlist(6).keySet(), 8)));
    }
}
