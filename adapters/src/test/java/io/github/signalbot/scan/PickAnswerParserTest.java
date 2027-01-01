package io.github.signalbot.scan;

import io.github.signalbot.application.scan.PickAnswer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** D-018: the shape of the review's answer. */
class PickAnswerParserTest {

    @Test
    void readsPicksAndRejections() {
        PickAnswer answer = PickAnswerParser.parse("""
                Here it is: {"picks":[
                  {"symbol":"ko","replaces":null,"reason":"Sells\\ndrinks","risk":"<b>Sugar tax</b>"},
                  {"symbol":"JPM","replaces":"BAC","reason":"r","risk":"k"}],
                 "rejected":[{"symbol":"XOM","reason":"oil"}]}""");

        assertThat(answer.picks()).containsExactly(
                new PickAnswer.Pick("KO", null, "Sells drinks", "‹b›Sugar tax‹/b›"),
                new PickAnswer.Pick("JPM", "BAC", "r", "k"));
        assertThat(answer.rejected()).containsExactly(new PickAnswer.Rejected("XOM", "oil"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "no list today", "{\"picks\": 3}", "{\"picks\":[{\"reason\":\"r\"}]}", "{\"picks\":[}"})
    void anythingElseIsUnreadable(String text) {
        assertThatThrownBy(() -> PickAnswerParser.parse(text))
                .isInstanceOf(PickAnswerParser.UnreadableAnswerException.class);
    }
}
