package dev.bladejava.test;

import com.sun.net.httpserver.HttpServer;
import dev.bladejava.internal.run.Execution;
import dev.bladejava.internal.run.LlmClient;
import dev.bladejava.internal.run.LlmClient.Endpoint;
import dev.bladejava.internal.run.LlmClient.Message;
import dev.bladejava.internal.run.LlmClient.Protocol;
import dev.bladejava.internal.run.LlmClient.StreamException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmClientStreamingTest {

    @Test
    void truncatedAndErroredSseStreamsFailAsRetryableStreamExceptions() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/anthropic-truncated", ex -> sendSse(ex, """
                event: message_start
                data: {"type":"message_start","message":{"usage":{"input_tokens":42}}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"halfway"}}

                """));
        server.createContext("/anthropic-error", ex -> sendSse(ex, """
                event: message_start
                data: {"type":"message_start","message":{"usage":{"input_tokens":19}}}

                event: error
                data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}

                """));
        server.createContext("/anthropic-truncated-tool", ex -> sendSse(ex, """
                event: message_start
                data: {"type":"message_start","message":{"usage":{"input_tokens":30}}}

                event: content_block_start
                data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tu_1","name":"search"}}

                event: content_block_delta
                data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\\"q\\":\\"cut"}}

                event: message_delta
                data: {"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":4096}}

                event: message_stop
                data: {"type":"message_stop"}

                """));
        server.createContext("/openai-truncated", ex -> sendSse(ex, """
                data: {"choices":[{"delta":{"content":"partial"}}]}

                """));
        server.createContext("/openai-error", ex -> sendSse(ex, """
                data: {"error":{"message":"rate limit reached"}}

                """));
        server.createContext("/gemini-truncated", ex -> sendSse(ex, """
                data: {"candidates":[{"content":{"role":"model","parts":[{"text":"partial"}]}}],"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":2}}

                """));
        server.createContext("/gemini-error", ex -> sendSse(ex, """
                data: {"error":{"code":503,"message":"unavailable"}}

                """));
        server.start();
        int port = server.getAddress().getPort();
        try {
            var msgs = List.of(Message.user("hello"));
            ScopedValue.where(Execution.SHOWER, _ -> {}).run(() -> {
                var aTrunc = assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.ANTHROPIC, URI.create("http://127.0.0.1:" + port + "/anthropic-truncated"), "claude", "claude", "k"),
                        "", msgs, List.of()));
                assertEquals(42, aTrunc.inputTokens());
                assertTrue(aTrunc.getMessage().contains("message_stop"), aTrunc.getMessage());

                var aErr = assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.ANTHROPIC, URI.create("http://127.0.0.1:" + port + "/anthropic-error"), "claude", "claude", "k"),
                        "", msgs, List.of()));
                assertEquals(19, aErr.inputTokens());
                assertTrue(aErr.getMessage().contains("stream error"), aErr.getMessage());

                var aTool = assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.ANTHROPIC, URI.create("http://127.0.0.1:" + port + "/anthropic-truncated-tool"), "claude", "claude", "k"),
                        "", msgs, List.of()));
                assertTrue(aTool.getMessage().contains("max_tokens"), aTool.getMessage());

                assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.OPENAI, URI.create("http://127.0.0.1:" + port + "/openai-truncated"), "gpt", "gpt", "k"),
                        "", msgs, List.of()));
                assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.OPENAI, URI.create("http://127.0.0.1:" + port + "/openai-error"), "gpt", "gpt", "k"),
                        "", msgs, List.of()));

                var gTrunc = assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.GEMINI, URI.create("http://127.0.0.1:" + port + "/gemini-truncated"), "gemini", "gemini", "k"),
                        "", msgs, List.of()));
                assertEquals(11, gTrunc.inputTokens());
                assertEquals(2, gTrunc.outputTokens());

                assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.GEMINI, URI.create("http://127.0.0.1:" + port + "/gemini-error"), "gemini", "gemini", "k"),
                        "", msgs, List.of()));
            });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void slowHealthyStreamCompletesWhileStalledStreamFailsOnIdleWatchdog() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/slow-healthy", ex -> {
            ex.getRequestBody().readAllBytes();
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            try (var out = ex.getResponseBody()) {
                String[] chunks = {
                        "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":5}}}\n\n",
                        "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"a\"}}\n\n",
                        "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"b\"}}\n\n",
                        "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"c\"}}\n\n",
                        "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":3}}\n\n",
                        "data: {\"type\":\"message_stop\"}\n\n"
                };
                for (var c : chunks) {
                    out.write(c.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(100);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        server.createContext("/stalled", ex -> {
            ex.getRequestBody().readAllBytes();
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            try (var out = ex.getResponseBody()) {
                out.write("data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":77}}}\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                Thread.sleep(5_000);
            } catch (IOException | InterruptedException ignored) {
                // expected when client closes stalled stream
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        try {
            var msgs = List.of(Message.user("stream"));
            ScopedValue.where(Execution.SHOWER, _ -> {}).call(() -> {
                // Total duration ~600ms > idleTimeout 300ms, yet every chunk arrives within 100ms -> must succeed!
                var ok = LlmClient.call(
                        new Endpoint(Protocol.ANTHROPIC, URI.create("http://127.0.0.1:" + port + "/slow-healthy"), "claude", "claude", "k"),
                        "", msgs, List.of(), Duration.ofSeconds(5), Duration.ofMillis(300));
                assertEquals("abc", ok.text());
                assertEquals(5, ok.inputTokens());
                assertEquals(3, ok.outputTokens());

                // Stalled stream stops sending after message_start -> idle watchdog must abort within ~250ms
                var stalled = assertThrows(StreamException.class, () -> LlmClient.call(
                        new Endpoint(Protocol.ANTHROPIC, URI.create("http://127.0.0.1:" + port + "/stalled"), "claude", "claude", "k"),
                        "", msgs, List.of(), Duration.ofSeconds(10), Duration.ofMillis(250)));
                assertEquals(77, stalled.inputTokens());
                assertTrue(stalled.getMessage().contains("stalled"), stalled.getMessage());
                return null;
            });
        } finally {
            server.stop(0);
        }
    }

    private static void sendSse(com.sun.net.httpserver.HttpExchange ex, String body) throws IOException {
        ex.getRequestBody().readAllBytes();
        ex.getResponseHeaders().set("Content-Type", "text/event-stream");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(200, bytes.length);
        try (var out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
