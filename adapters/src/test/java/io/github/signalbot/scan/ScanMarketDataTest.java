package io.github.signalbot.scan;

import io.github.signalbot.domain.model.DailyBar;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** D-017: the scan's reading of Alpaca, over a mock server. */
class ScanMarketDataTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 26);
    private static final LocalDate START = LocalDate.of(2026, 10, 27);

    private final RestClient.Builder tradingBuilder = RestClient.builder().baseUrl("https://trading.test");
    private final RestClient.Builder dataBuilder = RestClient.builder().baseUrl("https://data.test");
    private final MockRestServiceServer trading = MockRestServiceServer.bindTo(tradingBuilder).build();
    private final MockRestServiceServer data = MockRestServiceServer.bindTo(dataBuilder).build();
    private final ScanMarketData market =
            new ScanMarketData(new ScanAlpacaRequests(tradingBuilder.build(), dataBuilder.build()));

    private void dataAnswers(RequestMatcher request, String json) {
        data.expect(request).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private void calendarAnswers(String json) {
        trading.expect(requestTo("https://trading.test/v2/calendar?start=2026-12-12&end=2026-12-25"))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private static String bar(String date, String close) {
        return "{\"t\":\"" + date + "T05:00:00Z\",\"o\":" + close + ",\"h\":" + close + ",\"l\":" + close + ",\"c\":"
                + close + ",\"v\":100}";
    }

    @Test
    void followsThePagesAndJoinsThemInDateOrderWithoutToday() {
        dataAnswers(requestTo(allOf(containsString("symbols=AAA,BBB,CCC"), containsString("start=2026-10-27"),
                        containsString("adjustment=split"), containsString("feed=sip"),
                        not(containsString("page_token")))),
                "{\"bars\":{\"AAA\":[" + bar("2026-12-23", "10") + "]},\"next_page_token\":\"QUFB\"}");
        dataAnswers(requestTo(containsString("page_token=QUFB")),
                "{\"bars\":{\"AAA\":[" + bar("2026-12-26", "12") + "," + bar("2026-12-24", "11") + "],\"BBB\":["
                        + bar("2026-12-24", "20") + "]},\"next_page_token\":null}");

        ScanMarketData.Batch batch = market.bars(List.of("AAA", "BBB", "CCC"), START, TODAY);

        assertThat(batch.bars()).containsOnlyKeys("AAA", "BBB");
        assertThat(batch.bars().get("AAA")).extracting(DailyBar::date)
                .containsExactly(LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 24));
        assertThat(batch.refused()).isEmpty();
        data.verify();
    }

    @Test
    void anImpossibleBarRefusesItsSymbolOnly() {
        dataAnswers(requestTo(containsString("symbols=AAA,BBB")),
                "{\"bars\":{\"AAA\":[{\"t\":\"2026-12-24T05:00:00Z\",\"o\":5,\"h\":4,\"l\":6,\"c\":5,\"v\":1}],"
                        + "\"BBB\":["
                        + bar("2026-12-24", "20") + "]}}");

        ScanMarketData.Batch batch = market.bars(List.of("AAA", "BBB"), START, TODAY);

        assertThat(batch.bars()).containsOnlyKeys("BBB");
        assertThat(batch.refused().get("AAA")).contains("high 4 < low 6");
    }

    @Test
    void aBrokenAnswerFails() {
        for (String json : List.of("[]", "{\"bars\":[]}", "{\"bars\":{\"ZZZ\":[]}}",
                "{\"bars\":{\"AAA\":[{\"t\":\"2026-12-24T05:00:00Z\"}]}}", "{\"bars\":{},\"next_page_token\":7}")) {
            dataAnswers(requestTo(containsString("symbols=AAA")), json);
        }
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> market.bars(List.of("AAA"), START, TODAY))
                    .isInstanceOf(SourceFailureException.class);
        }
        data.verify();
    }

    @Test
    void aRepeatedPageTokenFailsInsteadOfLoopingForEver() {
        dataAnswers(requestTo(containsString("symbols=AAA")), "{\"bars\":{},\"next_page_token\":\"same\"}");
        dataAnswers(requestTo(containsString("page_token=same")), "{\"bars\":{},\"next_page_token\":\"same\"}");

        assertThatThrownBy(() -> market.bars(List.of("AAA"), START, TODAY)).hasMessageContaining("repeats: same");
    }

    @Test
    void theLastSessionComesFromTheCalendarSoAHolidayIsNotMissingData() {
        // Friday 2026-12-25 is a holiday
        calendarAnswers("[{\"date\":\"2026-12-23\"},{\"date\":\"2026-12-24\",\"open\":\"09:30\",\"close\":\"13:00\"}]");

        assertThat(market.lastCompletedSession(TODAY)).isEqualTo(LocalDate.of(2026, 12, 24));
    }

    @Test
    void anEmptyOrBrokenCalendarFails() {
        calendarAnswers("[]");
        calendarAnswers("[{\"day\":\"2026-12-24\"}]");
        calendarAnswers("{}");
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> market.lastCompletedSession(TODAY)).isInstanceOf(SourceFailureException.class);
        }
    }
}
