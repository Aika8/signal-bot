package io.github.signalbot.result;

import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.market.AlpacaBarsMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** D-019: SPY's start price and its growth with dividends. */
class SpyBarsTest {

    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://alpaca.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SpyBars spy = new SpyBars(builder.build(), new AlpacaBarsMapper());

    private static String bar(String day, String close) {
        return "{\"t\":\"" + day + "T05:00:00Z\",\"o\":" + close + ",\"h\":" + close + ",\"l\":" + close + ",\"c\":"
                + close + ",\"v\":1000}";
    }

    private static String bars(String... bars) {
        return "{\"bars\":[" + String.join(",", bars) + "],\"symbol\":\"SPY\",\"next_page_token\":null}";
    }

    @Test
    void theLastCloseIsOfACompletedSessionAndUnadjusted() {
        server.expect(queryParam("adjustment", "raw")).andExpect(queryParam("start", "2026-12-25"))
                .andRespond(withSuccess(bars(bar("2026-12-30", "688"), bar("2026-12-31", "690.5"),
                        bar("2027-01-04", "700")), MediaType.APPLICATION_JSON));

        assertThat(spy.lastClose(Instant.parse("2027-01-04T21:19:00Z")))
                .isEqualTo(new SpyBars.Close(LocalDate.parse("2026-12-31"), new BigDecimal("690.5")));
    }

    @Test
    void fromTwentyPastFourInNewYorkTodaysSessionCounts() {
        server.expect(queryParam("adjustment", "raw"))
                .andRespond(withSuccess(bars(bar("2026-12-31", "690.5"), bar("2027-01-04", "700")),
                        MediaType.APPLICATION_JSON));

        assertThat(spy.lastClose(Instant.parse("2027-01-04T21:20:00Z")).session()).isEqualTo("2027-01-04");
    }

    @Test
    void theGrowthIsTheNewestBarOverTheStartWithDividends() {
        server.expect(queryParam("adjustment", "all")).andExpect(queryParam("start", "2026-12-31"))
                .andRespond(withSuccess(bars(bar("2026-12-31", "680"), bar("2027-01-04", "690"),
                        bar("2027-01-05", "693.6")), MediaType.APPLICATION_JSON));

        assertThat(spy.growthSince(LocalDate.parse("2026-12-31"))).isEqualByComparingTo("1.02");
    }

    @Test
    void aMissingStartDayIsAFailure() {
        server.expect(queryParam("adjustment", "all"))
                .andRespond(withSuccess(bars(bar("2027-01-04", "690")), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> spy.growthSince(LocalDate.parse("2026-12-31")))
                .isInstanceOf(SourceFailureException.class).hasMessageContaining("not of 2026-12-31");
    }
}
