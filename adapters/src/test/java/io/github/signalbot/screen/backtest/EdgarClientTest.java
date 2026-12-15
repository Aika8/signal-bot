package io.github.signalbot.screen.backtest;

import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.edgar.Form4Parser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** BT-028 / D-010 §7: the EDGAR client, against synthetic fixtures only. */
class EdgarClientTest {

    /** A placeholder: the real value is Aika's and lives only in her environment. */
    private static final String UA = "signal-bot-test placeholder-contact";
    private static final Map<String, String> ENV = Map.of(EdgarClient.USER_AGENT_ENV, UA);

    private static final String DAILY = "https://www.sec.gov/Archives/edgar/daily-index/2024/QTR1/form.";
    private static final String DATA = "https://www.sec.gov/Archives/edgar/data/";

    private static final String A = "0009000001-24-000002";
    private static final String B = "0009000099-24-000003";
    private static final String C = "0009000003-24-000004";
    private static final String D = "0009000002-24-000007";

    @TempDir
    Path dataDir;

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    /** Fake monotonic time, advanced only by the fake sleeper. */
    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final List<Long> requestTimes = new ArrayList<>();

    private EdgarClient client() {
        return new EdgarClient(builder.build(), ENV, dataDir, now::get, d -> now.addAndGet(d.toNanos()));
    }

    private ResponseActions expect(String url) {
        return server.expect(requestTo(url))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("User-Agent", UA))
                .andExpect(request -> requestTimes.add(now.get()));
    }

    private static String fixture(String name) {
        try (InputStream in = EdgarClientTest.class.getResourceAsStream("/edgar/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String folder(String cik, String accession) {
        return DATA + cik + "/" + accession.replace("-", "") + "/";
    }

    private void expectFullRange() {
        expect(DAILY + "20240303.idx").andRespond(withStatus(HttpStatus.NOT_FOUND));
        expect(DAILY + "20240304.idx").andRespond(withSuccess(fixture("form-20240304.idx"), MediaType.TEXT_PLAIN));
        expect(DAILY + "20240305.idx").andRespond(withSuccess(fixture("form-20240305.idx"), MediaType.TEXT_PLAIN));
        expect(folder("9000001", A) + "index.json")
                .andRespond(withSuccess(fixture("index-" + A + ".json"), MediaType.APPLICATION_JSON));
        expect(folder("9000001", A) + "form4.xml")
                .andRespond(withSuccess(fixture("form4-one-purchase.xml"), MediaType.APPLICATION_XML));
        expect(folder("9000002", B) + "index.json")
                .andRespond(withSuccess(fixture("index-" + B + ".json"), MediaType.APPLICATION_JSON));
        expect(folder("9000002", B) + "wf-form4_170960000.XML")
                .andRespond(withSuccess(fixture("form4-two-owners.xml"), MediaType.APPLICATION_XML));
        expect(folder("9000003", C) + "index.json")
                .andRespond(withSuccess(fixture("index-" + C + ".json"), MediaType.APPLICATION_JSON));
        expect(folder("9000003", C) + "primary_doc.xml")
                .andRespond(withSuccess(fixture("form4a-amendment.xml"), MediaType.APPLICATION_XML));
        expect(folder("9000002", D) + "index.json")
                .andRespond(withSuccess(fixture("index-" + D + ".json"), MediaType.APPLICATION_JSON));
    }

    @Test
    void refusesToStartWithoutTheUserAgentAndNamesTheVariable() {
        RestClient http = builder.build();
        for (Map<String, String> env : List.of(Map.<String, String>of(), Map.of(EdgarClient.USER_AGENT_ENV, "  "))) {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> new EdgarClient(http, env, dataDir));
            assertTrue(e.getMessage().contains("SIGNALBOT_EDGAR_USER_AGENT"), e.getMessage());
        }
    }

    @Test
    void fetchesTheRangeKeepsForm4RowsAndDownloadsEachXml() throws IOException {
        expectFullRange();

        EdgarClient.Result result = client().fetch(LocalDate.of(2024, 3, 3), LocalDate.of(2024, 3, 5));

        server.verify();
        assertEquals(List.of(
                new EdgarClient.Filing(A, "9000001", LocalDate.of(2024, 3, 4)),
                new EdgarClient.Filing(B, "9000002", LocalDate.of(2024, 3, 4)),
                new EdgarClient.Filing(C, "9000003", LocalDate.of(2024, 3, 4)),
                new EdgarClient.Filing(D, "9000002", LocalDate.of(2024, 3, 5))), result.filings());
        assertEquals(3, result.downloaded());
        assertEquals(0, result.present());
        assertEquals(1, result.skipped().size());
        assertEquals(D, result.skipped().get(0).filing().accession());
        assertTrue(result.skipped().get(0).reason().contains("several"), result.skipped().get(0).reason());

        Path edgar = dataDir.resolve("edgar");
        // Sorted by filing date, then accession.
        assertEquals(List.of("accession,cik,filingDate",
                A + ",9000001,2024-03-04",
                C + ",9000003,2024-03-04",
                B + ",9000002,2024-03-04",
                D + ",9000002,2024-03-05"), Files.readAllLines(edgar.resolve("index.csv")));
        assertEquals(fixture("form4-one-purchase.xml"), Files.readString(edgar.resolve(A + ".xml")));
        assertEquals(fixture("form4-two-owners.xml"), Files.readString(edgar.resolve(B + ".xml")));
        assertEquals(fixture("form4a-amendment.xml"), Files.readString(edgar.resolve(C + ".xml")));
        assertFalse(Files.exists(edgar.resolve(D + ".xml")));
        // What is saved is the ownership XML the parser reads, not the .txt submission.
        assertFalse(new Form4Parser().parse(A, Files.readString(edgar.resolve(A + ".xml"))).isEmpty());
    }

    @Test
    void everyRequestStartsAtLeast100MillisecondsAfterThePrevious() {
        expectFullRange();

        client().fetch(LocalDate.of(2024, 3, 3), LocalDate.of(2024, 3, 5));

        assertEquals(10, requestTimes.size());
        for (int i = 1; i < requestTimes.size(); i++) {
            long gap = requestTimes.get(i) - requestTimes.get(i - 1);
            assertTrue(gap >= Duration.ofMillis(100).toNanos(), "gap before request " + i + ": " + gap + " ns");
        }
    }

    @Test
    void realClockKeepsTheGapToo() {
        List<Long> real = new ArrayList<>();
        for (String day : List.of("20240302", "20240303", "20240304")) {
            server.expect(requestTo(DAILY + day + ".idx"))
                    .andExpect(header("User-Agent", UA))
                    .andExpect(request -> real.add(System.nanoTime()))
                    .andRespond(withStatus(HttpStatus.NOT_FOUND));
        }

        EdgarClient.Result result = new EdgarClient(builder.build(), ENV, dataDir)
                .fetch(LocalDate.of(2024, 3, 2), LocalDate.of(2024, 3, 4));

        server.verify();
        assertTrue(result.filings().isEmpty());
        for (int i = 1; i < real.size(); i++) {
            assertTrue(real.get(i) - real.get(i - 1) >= Duration.ofMillis(100).toNanos());
        }
    }

    @Test
    void skipsFilingsAlreadyOnDiskAndDoesNotDuplicateIndexRows() throws IOException {
        Path edgar = Files.createDirectories(dataDir.resolve("edgar"));
        Files.writeString(edgar.resolve("index.csv"), "accession,cik,filingDate\n" + A + ",9000001,2024-03-04\n");
        Files.writeString(edgar.resolve(A + ".xml"), "already here");
        Files.writeString(edgar.resolve(B + ".xml"), "already here");
        Files.writeString(edgar.resolve(C + ".xml"), "already here");
        expect(DAILY + "20240304.idx").andRespond(withSuccess(fixture("form-20240304.idx"), MediaType.TEXT_PLAIN));

        EdgarClient.Result result = client().fetch(LocalDate.of(2024, 3, 4), LocalDate.of(2024, 3, 4));

        server.verify();
        assertEquals(0, result.downloaded());
        assertEquals(3, result.present());
        assertEquals("already here", Files.readString(edgar.resolve(A + ".xml")));
        assertEquals(List.of("accession,cik,filingDate",
                A + ",9000001,2024-03-04",
                C + ",9000003,2024-03-04",
                B + ",9000002,2024-03-04"), Files.readAllLines(edgar.resolve("index.csv")));
    }

    @Test
    void aFilingWithoutXmlIsSkipped() {
        expect(DAILY + "20240305.idx").andRespond(withSuccess(fixture("form-20240305.idx"), MediaType.TEXT_PLAIN));
        expect(folder("9000002", D) + "index.json")
                .andRespond(withSuccess(fixture("index-no-xml.json"), MediaType.APPLICATION_JSON));

        EdgarClient.Result result = client().fetch(LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 5));

        server.verify();
        assertEquals(1, result.skipped().size());
        assertTrue(result.skipped().get(0).reason().contains("no .xml"), result.skipped().get(0).reason());
    }

    @Test
    void aFailedRequestOtherThanAMissingDailyIndexThrows() {
        expect(DAILY + "20240304.idx").andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        SourceFailureException e = assertThrows(SourceFailureException.class,
                () -> client().fetch(LocalDate.of(2024, 3, 4), LocalDate.of(2024, 3, 4)));
        assertEquals("edgar", e.source());
        assertTrue(e.getMessage().contains("503"), e.getMessage());
    }

    @Test
    void aMissingFilingIndexThrows() {
        expect(DAILY + "20240305.idx").andRespond(withSuccess(fixture("form-20240305.idx"), MediaType.TEXT_PLAIN));
        expect(folder("9000002", D) + "index.json").andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThrows(SourceFailureException.class,
                () -> client().fetch(LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 5)));
    }

    @Test
    void fromAfterToIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> client().fetch(LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 4)));
    }
}
