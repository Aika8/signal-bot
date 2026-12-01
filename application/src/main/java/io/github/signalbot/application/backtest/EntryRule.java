package io.github.signalbot.application.backtest;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * An entry rule of the backtest (D-010 §1): history up to and including a day → ranked candidates. Pure: the same
 * inputs give the same candidates, and the rule reads nothing but its arguments — no bar after {@code day}, no
 * clock, no I/O.
 */
public interface EntryRule {

    /** @return a short, stable id of the rule, e.g. {@code R1} */
    String id();

    /** @return the rule's parameters by name, as the report shows them (starting values, D-005) */
    Map<String, String> parameters();

    /**
     * @param day    the day decided on, on its close; entry would be at the open of the next session (D-010 §3)
     * @param inputs per symbol, the adjusted and raw bars up to and including {@code day}
     * @return the candidates, best first; equal scores ordered by symbol; empty when nothing qualifies
     */
    List<Candidate> rank(LocalDate day, Map<String, RuleInput> inputs);
}
