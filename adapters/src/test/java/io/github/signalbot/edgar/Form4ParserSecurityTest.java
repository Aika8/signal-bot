package io.github.signalbot.edgar;

import com.sun.net.httpserver.HttpServer;
import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Form4Parser} refuses documents with a DTD: an external entity (XXE) pointing at a local file or a URL,
 * and nested entity expansion ("billion laughs"). Fixtures: {@code edgar/form4-xxe-external-entity.xml},
 * {@code edgar/form4-billion-laughs.xml}.
 */
class Form4ParserSecurityTest {

    private static final String ACCESSION = "0001234567-26-000666";
    private static final String SECRET = "SECRET-MARKER-7f3a9c";

    private final Form4Parser parser = new Form4Parser();

    private static String fixture(String name) throws IOException {
        try (InputStream in = Form4ParserSecurityTest.class.getResourceAsStream("/edgar/" + name)) {
            assertNotNull(in, "fixture missing: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String xxePointingAt(String uri) throws IOException {
        String xml = fixture("form4-xxe-external-entity.xml");
        assertTrue(xml.contains("@ENTITY_URI@"), "fixture placeholder missing");
        return xml.replace("@ENTITY_URI@", uri);
    }

    private static Path secretFile(Path dir) throws IOException {
        Path file = dir.resolve("secret.txt");
        Files.writeString(file, SECRET, StandardCharsets.UTF_8);
        return file;
    }

    /** The refusal happens at the DOCTYPE declaration, before any entity is declared, resolved or expanded. */
    private static void assertRefusedAtDoctype(SourceFailureException e) {
        assertEquals(Form4Parser.SOURCE, e.source());
        String message = e.getMessage();
        assertTrue(message.contains(ACCESSION), message);
        assertTrue(message.contains("DOCTYPE"), message);
        assertFalse(message.contains(SECRET), message);
    }

    @Test
    void externalEntityPointingAtLocalFileIsRefusedAndTheFileIsNotRead(@TempDir Path dir) throws IOException {
        String xml = xxePointingAt(secretFile(dir).toUri().toString());

        SourceFailureException e = assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml));

        assertRefusedAtDoctype(e);
        for (Throwable t = e; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains(SECRET), "file content leaked: " + t);
        }
    }

    @Test
    void externalEntityPointingAtUrlIsRefusedWithoutAnyRequest() throws IOException {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] body = SECRET.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String xml = xxePointingAt("http://127.0.0.1:" + server.getAddress().getPort() + "/secret");

            SourceFailureException e = assertThrows(SourceFailureException.class,
                    () -> parser.parse(ACCESSION, xml));

            assertRefusedAtDoctype(e);
            assertEquals(0, requests.get(), "the parser fetched the external entity");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void billionLaughsIsRefusedQuicklyWithoutExpansion() throws IOException {
        String xml = fixture("form4-billion-laughs.xml");

        SourceFailureException e = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> assertThrows(SourceFailureException.class, () -> parser.parse(ACCESSION, xml)));

        assertRefusedAtDoctype(e);
        assertFalse(e.getMessage().contains("lollol"), e.getMessage());
    }

    /**
     * Control: the XXE fixture is a working attack. A parser with JDK defaults does read the file into the
     * owner name, so the refusal above is the parser's doing, not a broken fixture.
     */
    @Test
    void controlTheXxeFixtureReadsTheFileWithAnUnhardenedParser(@TempDir Path dir) throws Exception {
        String xml = xxePointingAt(secretFile(dir).toUri().toString());

        Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));

        String ownerName = doc.getElementsByTagName("rptOwnerName").item(0).getTextContent();
        assertEquals(SECRET, ownerName.trim());
    }
}
