package io.github.signalbot.scan;

import io.github.signalbot.application.scan.ListedSecurity;
import io.github.signalbot.application.scan.ListingClass;
import io.github.signalbot.application.scan.ListingClassifier;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** D-017: the Nasdaq symbol file, on a few real lines of the file of 2026-12-29, and its failures. */
class NasdaqTradedParserTest {

    private static final URI URL = URI.create("https://symbols.test/nasdaqtraded.txt");

    private static String sample() throws IOException {
        return Files.readString(Path.of("src/test/resources/nasdaq/nasdaqtraded-sample.txt"));
    }

    @Test
    void readsNameFlagsAndStatus() throws IOException {
        Map<String, ListedSecurity> securities = NasdaqTradedParser.parse(sample());

        assertThat(securities).hasSize(18);
        assertThat(securities.get("AAPL"))
                .isEqualTo(new ListedSecurity("AAPL", "Apple Inc. - Common Stock", false, false, "N"));
        assertThat(securities.get("SPY").etf()).isTrue();
        assertThat(securities.get("ZVZZT").testIssue()).isTrue();
    }

    /** The left spelling is Alpaca's or another feed's, the row is Nasdaq's. */
    @ParameterizedTest
    @CsvSource({"BRK.B, BRK.B, COMMON_STOCK", "BRK-B, BRK.B, COMMON_STOCK", "BRK/B, BRK.B, COMMON_STOCK",
            "BAC.PRL, BAC$L, PREFERRED", "BESS.WS, BESS.W, WARRANT", "GLED.U, GLED.U, UNIT",
            "AIIA.R, AIIA.R, RIGHT", "TSM, TSM, DEPOSITARY_RECEIPT", "BABA, BABA, DEPOSITARY_RECEIPT",
            "ARCC, ARCC, FUND", "SPY, SPY, ETF", "ZVZZT, ZVZZT, TEST_ISSUE", "V, V, COMMON_STOCK"})
    void bothSpellingsFindTheRowAndItsKind(String asked, String inFile, ListingClass kind) throws IOException {
        ListedSecurity security = NasdaqTradedParser.parse(sample()).get(NasdaqTradedParser.key(asked));

        assertThat(security.symbol()).isEqualTo(inFile);
        assertThat(ListingClassifier.classify(security)).isEqualTo(kind);
    }

    @Test
    void aCutFileAMissingColumnAndABrokenLineFail() throws IOException {
        String text = sample();

        assertThatThrownBy(() -> NasdaqTradedParser.parse(text.substring(0, text.indexOf("File Creation Time"))))
                .isInstanceOf(SourceFailureException.class).hasMessageContaining("cut short");
        assertThatThrownBy(() -> NasdaqTradedParser.parse(text.replace("|ETF|", "|Fund|")))
                .isInstanceOf(SourceFailureException.class).hasMessageContaining("no column 'ETF'");
        assertThatThrownBy(() -> NasdaqTradedParser.parse(text.replace("Y|AAPL|Apple Inc. - Common Stock|", "Y|AAPL|")))
                .isInstanceOf(SourceFailureException.class).hasMessageContaining("line 3 cannot be read");
        assertThatThrownBy(() -> NasdaqTradedParser.parse("")).isInstanceOf(SourceFailureException.class);
        assertThatThrownBy(() -> NasdaqTradedParser.parse("<html>maintenance</html>"))
                .isInstanceOf(SourceFailureException.class);
    }

    @Test
    void aFileWithTooFewRowsOrAnHttpErrorFailsInsteadOfRunningUnfiltered() throws IOException {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(URL)).andRespond(withSuccess(sample(), MediaType.TEXT_PLAIN));
        server.expect(requestTo(URL)).andRespond(withSuccess(sample(), MediaType.TEXT_PLAIN));
        server.expect(requestTo(URL)).andRespond(withServerError());
        RestClient http = builder.build();

        assertThat(new NasdaqSymbolFile(http, URL, 18).securities()).hasSize(18);
        assertThatThrownBy(() -> new NasdaqSymbolFile(http, URL, 19).securities())
                .isInstanceOf(SourceFailureException.class)
                .hasMessageContaining("only 18 securities, at least 19 expected");
        assertThatThrownBy(() -> new NasdaqSymbolFile(http, URL, 1).securities())
                .isInstanceOf(HttpServerErrorException.class);
    }
}
