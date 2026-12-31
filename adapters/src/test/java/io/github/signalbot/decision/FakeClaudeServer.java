package io.github.signalbot.decision;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** A local HTTP server that answers like {@code POST /v1/messages}, so the real SDK client is used in tests. */
public final class FakeClaudeServer implements AutoCloseable {

    /** Status 0 drops the connection without an answer. */
    private record Reply(int status, String body) {
    }

    private static final Reply DROP = new Reply(0, "");

    private final HttpServer server;
    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final AtomicInteger requests = new AtomicInteger();

    public FakeClaudeServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/", this::answer);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** The builder of a client that talks to this server only. */
    public AnthropicOkHttpClient.Builder clientBuilder() {
        return AnthropicOkHttpClient.builder().apiKey("fixture").baseUrl(url());
    }

    public AnthropicClient client() {
        return clientBuilder().maxRetries(0).build();
    }

    public void reset() {
        replies.clear();
        requests.set(0);
    }

    public int requests() {
        return requests.get();
    }

    public FakeClaudeServer answers(String text, String stopReason, long input, long output) {
        replies.add(new Reply(200, """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"text","text":%s,"citations":null}],
                 "stop_reason":"%s","stop_sequence":null,
                 "usage":{"input_tokens":%d,"output_tokens":%d,"cache_creation_input_tokens":1000,
                          "cache_read_input_tokens":2000}}
                """.formatted(quoted(text), stopReason, input, output)));
        return this;
    }

    public FakeClaudeServer fails(int status) {
        replies.add(new Reply(status, "{\"type\":\"error\",\"error\":{\"type\":\"api_error\",\"message\":\"fixture "
                + status + "\"}}"));
        return this;
    }

    public FakeClaudeServer dropsTheConnection() {
        replies.add(DROP);
        return this;
    }

    private void answer(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        exchange.getRequestBody().readAllBytes();
        Reply reply = replies.poll();
        if (reply == null) {
            reply = new Reply(500, "{}");
        }
        if (reply.status() == 0) {
            exchange.close();
            return;
        }
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static String quoted(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
