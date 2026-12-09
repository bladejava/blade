package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Job;
import dev.bladejava.Model;
import dev.bladejava.internal.model.JsonCodec;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * HTTP protocol adapters for Anthropic Messages, OpenAI/OpenRouter/DeepSeek/MODEL_URL Chat Completions,
 * and Google Gemini APIs. Streams text deltas live via {@link Job#show(String)}.
 */
public final class LlmClient {
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    public enum Protocol { ANTHROPIC, OPENAI, GEMINI }

    public record ToolSpec(String name, String description, Map<String, Object> inputSchema) {}

    public record ToolCall(String id, String name, Map<String, Object> arguments) {}

    public record Message(String role, String text, List<ToolCall> toolCalls, String toolCallId, String toolName) {
        public static Message user(String text) {
            return new Message("user", text, List.of(), null, null);
        }

        public static Message assistant(String text, List<ToolCall> toolCalls) {
            return new Message("assistant", text == null ? "" : text, toolCalls == null ? List.of() : List.copyOf(toolCalls), null, null);
        }

        public static Message tool(String toolCallId, String toolName, String content) {
            return new Message("tool", content == null ? "" : content, List.of(), toolCallId, toolName);
        }
    }

    public record Result(String text, List<ToolCall> toolCalls, String model, int inputTokens, int outputTokens, long durationMs) {}

    public record Endpoint(Protocol protocol, URI uri, String wireModel, String reportedModel, String apiKey) {}

    private LlmClient() {}

    public static Endpoint resolve(SettingsStore settings, Optional<String> modelOverride) {
        String configured = modelOverride.orElseGet(() -> settings.bladeString("model", "")).strip();
        if (configured.isEmpty()) {
            throw new SettingsStore.Unset("blade", List.of("model"));
        }
        String customUrl = settings.bladeString("modelUrl", "").strip();
        String customKey = settings.bladeString("modelKey", "").strip();
        String lower = configured.toLowerCase(Locale.ROOT);

        if (lower.startsWith("claude")) {
            String key = !customUrl.isEmpty() && !customKey.isEmpty() ? customKey : settings.bladeString("anthropicApiKey", "").strip();
            if (key.isEmpty()) throw new SettingsStore.Unset("blade", List.of("anthropicApiKey"));
            String url = customUrl.isEmpty() ? "https://api.anthropic.com/v1/messages" : customUrl;
            return new Endpoint(Protocol.ANTHROPIC, URI.create(url), configured, configured, key);
        }
        if (lower.startsWith("gemini")) {
            String key = !customUrl.isEmpty() && !customKey.isEmpty() ? customKey : settings.bladeString("geminiApiKey", "").strip();
            if (key.isEmpty()) throw new SettingsStore.Unset("blade", List.of("geminiApiKey"));
            String url;
            if (customUrl.isEmpty()) {
                url = "https://generativelanguage.googleapis.com/v1beta/models/" + configured + ":streamGenerateContent?alt=sse";
            } else if (customUrl.contains("generateContent")) {
                url = customUrl;
            } else {
                url = stripSlash(customUrl) + "/v1beta/models/" + configured + ":streamGenerateContent?alt=sse";
            }
            return new Endpoint(Protocol.GEMINI, URI.create(url), configured, configured, key);
        }
        if (!customUrl.isEmpty()) {
            String key = customKey;
            String wireModel = configured;
            if (lower.startsWith("openrouter/")) {
                wireModel = configured.substring("openrouter/".length());
                if (key.isEmpty()) key = settings.bladeString("openrouterApiKey", "").strip();
            } else if (lower.startsWith("deepseek/")) {
                wireModel = configured.substring("deepseek/".length());
                if (key.isEmpty()) key = settings.bladeString("deepseekApiKey", "").strip();
            } else if (key.isEmpty()) {
                key = settings.bladeString("openaiApiKey", "").strip();
            }
            if (key.isEmpty()) throw new SettingsStore.Unset("blade", List.of("modelKey"));
            String url = customUrl.endsWith("/chat/completions") ? customUrl : stripSlash(customUrl) + "/chat/completions";
            return new Endpoint(Protocol.OPENAI, URI.create(url), wireModel, configured, key);
        }
        if (lower.startsWith("openrouter/")) {
            String key = settings.bladeString("openrouterApiKey", "").strip();
            if (key.isEmpty()) throw new SettingsStore.Unset("blade", List.of("openrouterApiKey"));
            return new Endpoint(Protocol.OPENAI, URI.create("https://openrouter.ai/api/v1/chat/completions"),
                    configured.substring("openrouter/".length()), configured, key);
        }
        if (lower.startsWith("deepseek/")) {
            String key = settings.bladeString("deepseekApiKey", "").strip();
            if (key.isEmpty()) throw new SettingsStore.Unset("blade", List.of("deepseekApiKey"));
            return new Endpoint(Protocol.OPENAI, URI.create("https://api.deepseek.com/chat/completions"),
                    configured.substring("deepseek/".length()), configured, key);
        }
        String key = settings.bladeString("openaiApiKey", "").strip();
        if (key.isEmpty()) throw new SettingsStore.Unset("blade", List.of("openaiApiKey"));
        return new Endpoint(Protocol.OPENAI, URI.create("https://api.openai.com/v1/chat/completions"), configured, configured, key);
    }

    public static Result call(Endpoint endpoint, String systemPrompt, List<Message> messages, List<ToolSpec> tools) throws Exception {
        long start = System.nanoTime();
        String payload = switch (endpoint.protocol) {
            case ANTHROPIC -> buildAnthropicRequest(endpoint.wireModel, systemPrompt, messages, tools);
            case OPENAI -> buildOpenAiRequest(endpoint.wireModel, systemPrompt, messages, tools);
            case GEMINI -> buildGeminiRequest(systemPrompt, messages, tools);
        };
        var builder = HttpRequest.newBuilder(endpoint.uri)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        switch (endpoint.protocol) {
            case ANTHROPIC -> {
                builder.header("x-api-key", endpoint.apiKey);
                builder.header("anthropic-version", "2023-06-01");
            }
            case OPENAI -> builder.header("Authorization", "Bearer " + endpoint.apiKey);
            case GEMINI -> builder.header("x-goog-api-key", endpoint.apiKey);
        }

        var response = HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var in = response.body()) {
            if (response.statusCode() >= 400) {
                String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                if (body.length() > 500) body = body.substring(0, 500);
                throw new IOException("Model API (" + endpoint.protocol + ") returned HTTP " + response.statusCode() + ": " + body);
            }
            var contentType = response.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
            boolean sse = contentType.contains("text/event-stream");
            var parsed = switch (endpoint.protocol) {
                case ANTHROPIC -> sse ? parseAnthropicSse(in) : parseAnthropicJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                case OPENAI -> sse ? parseOpenAiSse(in) : parseOpenAiJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                case GEMINI -> sse ? parseGeminiSse(in) : parseGeminiJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            };
            long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
            return new Result(parsed.text, parsed.toolCalls, endpoint.reportedModel, parsed.inputTokens, parsed.outputTokens, durationMs);
        }
    }

    private record Parsed(String text, List<ToolCall> toolCalls, int inputTokens, int outputTokens) {}

    // ---- Anthropic Messages API

    public static String buildAnthropicRequest(String model, String systemPrompt, List<Message> messages, List<ToolSpec> tools) {
        var req = new LinkedHashMap<String, Object>();
        req.put("model", model);
        req.put("max_tokens", 4096);
        req.put("stream", true);
        if (systemPrompt != null && !systemPrompt.isBlank()) req.put("system", systemPrompt);

        var outMsgs = new ArrayList<Map<String, Object>>();
        int i = 0;
        while (i < messages.size()) {
            var m = messages.get(i);
            if (m.role.equals("user")) {
                outMsgs.add(JsonCodec.object("role", "user", "content", m.text));
                i++;
            } else if (m.role.equals("assistant")) {
                var blocks = new ArrayList<Map<String, Object>>();
                if (m.text != null && !m.text.isEmpty()) {
                    blocks.add(JsonCodec.object("type", "text", "text", m.text));
                }
                for (var tc : m.toolCalls) {
                    blocks.add(JsonCodec.object("type", "tool_use", "id", tc.id, "name", tc.name, "input", tc.arguments));
                }
                outMsgs.add(JsonCodec.object("role", "assistant", "content", blocks));
                i++;
            } else if (m.role.equals("tool")) {
                var blocks = new ArrayList<Map<String, Object>>();
                while (i < messages.size() && messages.get(i).role.equals("tool")) {
                    var tm = messages.get(i++);
                    blocks.add(JsonCodec.object("type", "tool_result", "tool_use_id", tm.toolCallId, "content", tm.text));
                }
                outMsgs.add(JsonCodec.object("role", "user", "content", blocks));
            } else {
                i++;
            }
        }
        req.put("messages", outMsgs);

        if (!tools.isEmpty()) {
            var toolList = new ArrayList<Map<String, Object>>();
            for (var t : tools) {
                toolList.add(JsonCodec.object("name", t.name, "description", t.description, "input_schema", t.inputSchema));
            }
            req.put("tools", toolList);
        }
        return JsonCodec.print(req);
    }

    private static Parsed parseAnthropicJson(String body) {
        var root = JsonCodec.parseObject(body);
        var text = new StringBuilder();
        var calls = new ArrayList<ToolCall>();
        if (root.get("content") instanceof List<?> blocks) {
            for (var item : blocks) {
                if (!(item instanceof Map<?, ?> block)) continue;
                var type = String.valueOf(block.get("type"));
                if (type.equals("text") && block.get("text") instanceof String s) {
                    text.append(s);
                    Job.show(s);
                } else if (type.equals("tool_use")) {
                    String id = String.valueOf(block.get("id"));
                    String name = String.valueOf(block.get("name"));
                    var args = toStringMap(block.get("input"));
                    calls.add(new ToolCall(id, name, args));
                }
            }
        }
        int inTok = 0;
        int outTok = 0;
        if (root.get("usage") instanceof Map<?, ?> usage) {
            inTok = intVal(usage.get("input_tokens"));
            outTok = intVal(usage.get("output_tokens"));
        }
        return new Parsed(text.toString(), calls, inTok, outTok);
    }

    private static Parsed parseAnthropicSse(java.io.InputStream in) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        var text = new StringBuilder();
        var toolId = new TreeMap<Integer, String>();
        var toolName = new TreeMap<Integer, String>();
        var toolJson = new TreeMap<Integer, StringBuilder>();
        int inTok = 0;
        int outTok = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.startsWith("data:")) continue;
            var data = line.substring(5).strip();
            if (data.isEmpty() || data.equals("[DONE]")) continue;
            var ev = JsonCodec.parseObject(data);
            var type = String.valueOf(ev.get("type"));
            if (type.equals("message_start") && ev.get("message") instanceof Map<?, ?> msg && msg.get("usage") instanceof Map<?, ?> usage) {
                inTok = intVal(usage.get("input_tokens"));
            } else if (type.equals("content_block_start") && ev.get("content_block") instanceof Map<?, ?> block) {
                int idx = intVal(ev.get("index"));
                if ("tool_use".equals(block.get("type"))) {
                    toolId.put(idx, String.valueOf(block.get("id")));
                    toolName.put(idx, String.valueOf(block.get("name")));
                    toolJson.put(idx, new StringBuilder());
                }
            } else if (type.equals("content_block_delta") && ev.get("delta") instanceof Map<?, ?> delta) {
                var dtype = String.valueOf(delta.get("type"));
                if (dtype.equals("text_delta") && delta.get("text") instanceof String s) {
                    text.append(s);
                    Job.show(s);
                } else if (dtype.equals("input_json_delta") && delta.get("partial_json") instanceof String part) {
                    int idx = intVal(ev.get("index"));
                    toolJson.computeIfAbsent(idx, _ -> new StringBuilder()).append(part);
                }
            } else if (type.equals("message_delta") && ev.get("usage") instanceof Map<?, ?> usage) {
                outTok = intVal(usage.get("output_tokens"));
            }
        }
        var calls = new ArrayList<ToolCall>();
        for (var idx : toolId.keySet()) {
            var rawJson = toolJson.getOrDefault(idx, new StringBuilder()).toString().strip();
            var args = rawJson.isEmpty() ? Map.<String, Object>of() : JsonCodec.parseObject(rawJson);
            calls.add(new ToolCall(toolId.get(idx), toolName.get(idx), args));
        }
        return new Parsed(text.toString(), calls, inTok, outTok);
    }

    // ---- OpenAI / OpenRouter / DeepSeek / MODEL_URL Chat Completions API

    public static String buildOpenAiRequest(String model, String systemPrompt, List<Message> messages, List<ToolSpec> tools) {
        var req = new LinkedHashMap<String, Object>();
        req.put("model", model);
        req.put("stream", true);
        req.put("stream_options", JsonCodec.object("include_usage", true));

        var outMsgs = new ArrayList<Map<String, Object>>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            outMsgs.add(JsonCodec.object("role", "system", "content", systemPrompt));
        }
        for (var m : messages) {
            if (m.role.equals("user")) {
                outMsgs.add(JsonCodec.object("role", "user", "content", m.text));
            } else if (m.role.equals("assistant")) {
                var msg = new LinkedHashMap<String, Object>();
                msg.put("role", "assistant");
                msg.put("content", m.text == null || m.text.isEmpty() ? null : m.text);
                if (!m.toolCalls.isEmpty()) {
                    var tcs = new ArrayList<Map<String, Object>>();
                    for (var tc : m.toolCalls) {
                        tcs.add(JsonCodec.object("id", tc.id, "type", "function",
                                "function", JsonCodec.object("name", tc.name, "arguments", JsonCodec.print(tc.arguments))));
                    }
                    msg.put("tool_calls", tcs);
                }
                outMsgs.add(msg);
            } else if (m.role.equals("tool")) {
                outMsgs.add(JsonCodec.object("role", "tool", "tool_call_id", m.toolCallId, "content", m.text));
            }
        }
        req.put("messages", outMsgs);

        if (!tools.isEmpty()) {
            var toolList = new ArrayList<Map<String, Object>>();
            for (var t : tools) {
                toolList.add(JsonCodec.object("type", "function",
                        "function", JsonCodec.object("name", t.name, "description", t.description, "parameters", t.inputSchema)));
            }
            req.put("tools", toolList);
        }
        return JsonCodec.print(req);
    }

    private static Parsed parseOpenAiJson(String body) {
        var root = JsonCodec.parseObject(body);
        var text = new StringBuilder();
        var calls = new ArrayList<ToolCall>();
        if (root.get("choices") instanceof List<?> choices && !choices.isEmpty()
                && choices.getFirst() instanceof Map<?, ?> choice
                && choice.get("message") instanceof Map<?, ?> msg) {
            if (msg.get("content") instanceof String s && !s.isEmpty()) {
                text.append(s);
                Job.show(s);
            }
            if (msg.get("tool_calls") instanceof List<?> tcs) {
                for (var item : tcs) {
                    if (!(item instanceof Map<?, ?> tc)) continue;
                    String id = String.valueOf(tc.get("id"));
                    if (tc.get("function") instanceof Map<?, ?> fn) {
                        String name = String.valueOf(fn.get("name"));
                        var rawArgs = fn.get("arguments");
                        var args = rawArgs instanceof String s && !s.isBlank() ? JsonCodec.parseObject(s) : toStringMap(rawArgs);
                        calls.add(new ToolCall(id, name, args));
                    }
                }
            }
        }
        int inTok = 0;
        int outTok = 0;
        if (root.get("usage") instanceof Map<?, ?> usage) {
            inTok = intVal(usage.get("prompt_tokens"));
            outTok = intVal(usage.get("completion_tokens"));
        }
        return new Parsed(text.toString(), calls, inTok, outTok);
    }

    private static Parsed parseOpenAiSse(java.io.InputStream in) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        var text = new StringBuilder();
        var toolId = new TreeMap<Integer, String>();
        var toolName = new TreeMap<Integer, String>();
        var toolJson = new TreeMap<Integer, StringBuilder>();
        int inTok = 0;
        int outTok = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.startsWith("data:")) continue;
            var data = line.substring(5).strip();
            if (data.isEmpty() || data.equals("[DONE]")) continue;
            var chunk = JsonCodec.parseObject(data);
            if (chunk.get("usage") instanceof Map<?, ?> usage) {
                inTok = intVal(usage.get("prompt_tokens"));
                outTok = intVal(usage.get("completion_tokens"));
            }
            if (chunk.get("choices") instanceof List<?> choices && !choices.isEmpty()
                    && choices.getFirst() instanceof Map<?, ?> choice
                    && choice.get("delta") instanceof Map<?, ?> delta) {
                if (delta.get("content") instanceof String s && !s.isEmpty()) {
                    text.append(s);
                    Job.show(s);
                }
                if (delta.get("tool_calls") instanceof List<?> tcs) {
                    for (var item : tcs) {
                        if (!(item instanceof Map<?, ?> tc)) continue;
                        int idx = intVal(tc.get("index"));
                        if (tc.get("id") instanceof String id && !id.isEmpty()) toolId.put(idx, id);
                        if (tc.get("function") instanceof Map<?, ?> fn) {
                            if (fn.get("name") instanceof String name && !name.isEmpty()) toolName.put(idx, name);
                            if (fn.get("arguments") instanceof String part) {
                                toolJson.computeIfAbsent(idx, _ -> new StringBuilder()).append(part);
                            }
                        }
                    }
                }
            }
        }
        var calls = new ArrayList<ToolCall>();
        for (var idx : toolName.keySet()) {
            var rawJson = toolJson.getOrDefault(idx, new StringBuilder()).toString().strip();
            var args = rawJson.isEmpty() ? Map.<String, Object>of() : JsonCodec.parseObject(rawJson);
            calls.add(new ToolCall(toolId.getOrDefault(idx, "call_" + idx), toolName.get(idx), args));
        }
        return new Parsed(text.toString(), calls, inTok, outTok);
    }

    // ---- Gemini API

    public static String buildGeminiRequest(String systemPrompt, List<Message> messages, List<ToolSpec> tools) {
        var req = new LinkedHashMap<String, Object>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            req.put("systemInstruction", JsonCodec.object("parts", List.of(JsonCodec.object("text", systemPrompt))));
        }
        var contents = new ArrayList<Map<String, Object>>();
        int i = 0;
        while (i < messages.size()) {
            var m = messages.get(i);
            if (m.role.equals("user")) {
                contents.add(JsonCodec.object("role", "user", "parts", List.of(JsonCodec.object("text", m.text))));
                i++;
            } else if (m.role.equals("assistant")) {
                var parts = new ArrayList<Map<String, Object>>();
                if (m.text != null && !m.text.isEmpty()) parts.add(JsonCodec.object("text", m.text));
                for (var tc : m.toolCalls) {
                    parts.add(JsonCodec.object("functionCall", JsonCodec.object("name", tc.name, "args", tc.arguments)));
                }
                contents.add(JsonCodec.object("role", "model", "parts", parts));
                i++;
            } else if (m.role.equals("tool")) {
                var parts = new ArrayList<Map<String, Object>>();
                while (i < messages.size() && messages.get(i).role.equals("tool")) {
                    var tm = messages.get(i++);
                    parts.add(JsonCodec.object("functionResponse", JsonCodec.object("name", tm.toolName, "response", JsonCodec.object("result", tm.text))));
                }
                contents.add(JsonCodec.object("role", "user", "parts", parts));
            } else {
                i++;
            }
        }
        req.put("contents", contents);

        if (!tools.isEmpty()) {
            var decls = new ArrayList<Map<String, Object>>();
            for (var t : tools) {
                decls.add(JsonCodec.object("name", t.name, "description", t.description, "parameters", stripAdditionalProperties(t.inputSchema)));
            }
            req.put("tools", List.of(JsonCodec.object("functionDeclarations", decls)));
        }
        return JsonCodec.print(req);
    }

    private static Map<String, Object> stripAdditionalProperties(Map<String, Object> schema) {
        var out = new LinkedHashMap<String, Object>();
        for (var e : schema.entrySet()) {
            if (e.getKey().equals("additionalProperties")) continue;
            if (e.getValue() instanceof Map<?, ?> sub) {
                out.put(e.getKey(), stripAdditionalProperties(toStringMap(sub)));
            } else {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private static Parsed parseGeminiJson(String body) {
        var text = new StringBuilder();
        var calls = new ArrayList<ToolCall>();
        int[] tokens = {0, 0};
        Object parsed = JsonCodec.parse(body);
        if (parsed instanceof List<?> chunks) {
            for (var item : chunks) {
                if (item instanceof Map<?, ?> map) accumulateGeminiChunk(map, text, calls, tokens);
            }
        } else if (parsed instanceof Map<?, ?> map) {
            accumulateGeminiChunk(map, text, calls, tokens);
        }
        return new Parsed(text.toString(), calls, tokens[0], tokens[1]);
    }

    private static Parsed parseGeminiSse(java.io.InputStream in) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        var text = new StringBuilder();
        var calls = new ArrayList<ToolCall>();
        int[] tokens = {0, 0};
        String line;
        while ((line = reader.readLine()) != null) {
            if (!line.startsWith("data:")) continue;
            var data = line.substring(5).strip();
            if (data.isEmpty() || data.equals("[DONE]")) continue;
            accumulateGeminiChunk(JsonCodec.parseObject(data), text, calls, tokens);
        }
        return new Parsed(text.toString(), calls, tokens[0], tokens[1]);
    }

    private static void accumulateGeminiChunk(Map<?, ?> chunk, StringBuilder text, List<ToolCall> calls, int[] tokens) {
        if (chunk.get("usageMetadata") instanceof Map<?, ?> usage) {
            tokens[0] = Math.max(tokens[0], intVal(usage.get("promptTokenCount")));
            tokens[1] = Math.max(tokens[1], intVal(usage.get("candidatesTokenCount")));
        }
        if (chunk.get("candidates") instanceof List<?> candidates && !candidates.isEmpty()
                && candidates.getFirst() instanceof Map<?, ?> cand
                && cand.get("content") instanceof Map<?, ?> content
                && content.get("parts") instanceof List<?> parts) {
            for (var partObj : parts) {
                if (!(partObj instanceof Map<?, ?> part)) continue;
                if (part.get("text") instanceof String s && !s.isEmpty()) {
                    text.append(s);
                    Job.show(s);
                }
                if (part.get("functionCall") instanceof Map<?, ?> fc) {
                    String name = String.valueOf(fc.get("name"));
                    var args = toStringMap(fc.get("args"));
                    calls.add(new ToolCall("gemini_call_" + calls.size(), name, args));
                }
            }
        }
    }

    // ---- Helpers

    private static Map<String, Object> toStringMap(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) return Map.of();
        var out = new LinkedHashMap<String, Object>();
        map.forEach((k, v) -> out.put(String.valueOf(k), v));
        return out;
    }

    private static int intVal(Object raw) {
        return raw instanceof Number n ? n.intValue() : 0;
    }

    private static String stripSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
