package io.github.signalbot;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CLAUDE.md and D-011: no order port, method or adapter, not even a stub. {@code NoOrderPortTest} covers the
 * domain ports; this test scans the adapter and application sources and the adapter resources for an Alpaca
 * trading endpoint or a method declaration that would place, submit, send, cancel or replace an order.
 */
class NoOrderAdapterTest {

    private static final Path ADAPTER_SOURCES = Path.of("src/main/java");
    private static final Path APPLICATION_SOURCES = Path.of("../application/src/main/java");
    private static final Path ADAPTER_RESOURCES = Path.of("src/main/resources");

    private static final Pattern TRADING_ENDPOINT = Pattern.compile("/v2/(orders|positions)\\b");
    private static final Pattern ORDER_METHOD_DECLARATION = Pattern.compile(
            "[\\w>\\]?]\\s+((?i:\\b(?:place|submit|send|cancel|replace)\\w*order)\\w*)\\s*\\(");

    @Test
    void noAdapterOrApplicationCodeCanPlaceAnOrder() throws IOException {
        List<Path> files = new ArrayList<>();
        files.addAll(filesUnder(ADAPTER_SOURCES, true));
        files.addAll(filesUnder(APPLICATION_SOURCES, true));
        files.addAll(filesUnder(ADAPTER_RESOURCES, false));

        List<String> violations = new ArrayList<>();
        for (Path file : files) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.ISO_8859_1);
            for (int i = 0; i < lines.size(); i++) {
                String reason = violation(lines.get(i));
                if (reason != null) {
                    violations.add(file.normalize() + ":" + (i + 1) + " " + reason + ": " + lines.get(i).strip());
                }
            }
        }

        assertTrue(violations.isEmpty(), "code that could place an order:\n" + String.join("\n", violations));
    }

    @Test
    void matcherFlagsOrderMethodsAndTradingEndpoints() {
        assertTrue(violation("    void placeOrder(Order order);") != null);
        assertTrue(violation("    public OrderId submitMarketOrder (String symbol) {") != null);
        assertTrue(violation("    private void cancelOrders(List<String> ids) {") != null);
        assertTrue(violation("    List<Order> replaceOrder(") != null);
        assertTrue(violation("    String[] SENDORDER(") != null);
        assertTrue(violation("        .uri(\"/v2/orders\")") != null);
        assertTrue(violation("      path: /v2/positions") != null);
    }

    @Test
    void matcherLeavesOrdinaryCodeAlone() {
        assertFalse(violation("    BigDecimal reservedByOpenBuyOrders(Holding holding) {") != null);
        assertFalse(violation("        ExecutionService.submit(task);") != null);
        assertFalse(violation("        executor.submit(() -> run());") != null);
        assertFalse(violation("    void send(String message) {") != null);
        assertFalse(violation("    trading-url: https://paper-api.alpaca.markets") != null);
        assertFalse(violation("        .uri(\"/v2/clock\")") != null);
    }

    private static String violation(String line) {
        if (TRADING_ENDPOINT.matcher(line).find()) {
            return "Alpaca trading endpoint";
        }
        var method = ORDER_METHOD_DECLARATION.matcher(line);
        if (method.find()) {
            return "order method " + method.group(1);
        }
        return null;
    }

    private static List<Path> filesUnder(Path root, boolean javaOnly) throws IOException {
        assertTrue(Files.isDirectory(root), "missing directory " + root.toAbsolutePath().normalize());
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(Files::isRegularFile)
                    .filter(p -> !javaOnly || p.toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
        assertFalse(files.isEmpty(), "no files found under " + root.toAbsolutePath().normalize());
        return files;
    }
}
