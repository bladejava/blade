package dev.bladejava.internal.web;

import dev.bladejava.internal.model.Problems;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.internal.run.BladeApp;

import dev.bladejava.Problem;
import dev.bladejava.Response;
import dev.bladejava.User;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Answer;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Limit;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Types;
import dev.bladejava.internal.run.SettingsStore;

import com.sun.net.httpserver.Headers;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The same actions as MCP tools, over Streamable HTTP.
 * Every request stands alone, as https://modelcontextprotocol.io/specification/2026-07-28 wants. Clients of the
 * versions before it say hello first with initialize, send fewer headers, and get the same answers.
 */
public final class Mcp {
    private static final String VERSION = "3.0.0-alpha.1";
    private static final String CURRENT = "2026-07-28";
    private static final List<String> OLDER = List.of("2025-11-25", "2025-06-18", "2025-03-26");
    private static final List<String> SUPPORTED = Stream.concat(Stream.of(CURRENT), OLDER.stream()).toList();
    private static final String KEY = "idempotency_key";
    private static final String META = "io.modelcontextprotocol/";

    private static final Map<String, Object> JOB_TOOL = JsonCodec.object("name", "blade_job",
            "description", "Show a job that was not over when its tool answered: what it waits for, and its result when it is done. "
                    + "Its questions are for a person, who answers them elsewhere.",
            "inputSchema", JsonCodec.object("type", "object", "properties", JsonCodec.object("job", JsonCodec.object("type", "integer")),
                    "required", List.of("job"), "additionalProperties", false),
            "annotations", JsonCodec.object("readOnlyHint", true, "destructiveHint", false));

    private static final int PARSE_ERROR = -32700;
    private static final int INVALID_REQUEST = -32600;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int HEADER_MISMATCH = -32020;
    private static final int UNSUPPORTED_VERSION = -32022;

    /** A JSON-RPC message. The id is null for a notification, which gets no answer. */
    private record Message(Object id, String method, Map<?, ?> params) {
        public Object meta(String name) {
            return params.get("_meta") instanceof Map<?, ?> meta ? meta.get(META + name) : null;
        }
    }

    /** An error of the protocol itself. A failed action is an ordinary result with isError. */
    private static final class RpcError extends Exception {
        public final int status;
        public final Map<String, Object> error;

        public RpcError(int status, int code, String message) {
            this.status = status;
            error = JsonCodec.object("code", code, "message", message);
        }
    }

    private final BladeApp blade;
    private final Map<String, Object> serverInfo;

    public Mcp(BladeApp blade) {
        this.blade = blade;
        serverInfo = JsonCodec.object("name", blade.name, "version", VERSION);
    }

    public Http.Reply reply(Headers headers, String body, Optional<User> user, String ip) {
        Object id = null;
        try {
            var message = parse(body);
            id = message.id;
            if (id == null) return Http.Reply.empty(202);
            var result = usesCurrentVersion(headers, message) ? currentResult(headers, message, user, ip) : olderResult(message, user, ip);
            return Http.Reply.json(200, JsonCodec.object("jsonrpc", "2.0", "id", id, "result", result));
        } catch (RpcError e) {
            var answer = JsonCodec.object("jsonrpc", "2.0", "error", e.error);
            if (id != null) answer.put("id", id);
            return Http.Reply.json(e.status, answer);
        }
    }

    private static Message parse(String body) throws RpcError {
        Object json;
        try {
            json = JsonCodec.parse(body);
        } catch (Problem e) {
            throw new RpcError(400, PARSE_ERROR, e.getMessage());
        }
        if (!(json instanceof Map<?, ?> message) || !"2.0".equals(message.get("jsonrpc"))
                || !(message.get("method") instanceof String method)) {
            throw new RpcError(400, INVALID_REQUEST, "Send one JSON-RPC message with \"jsonrpc\":\"2.0\" and a method");
        }
        var id = message.get("id");
        if (message.containsKey("id") && !(id instanceof String || id instanceof BigDecimal)) {
            throw new RpcError(400, INVALID_REQUEST, "The id must be text or a number");
        }
        return switch (message.get("params")) {
            case null -> new Message(id, method, Map.of());
            case Map<?, ?> params -> new Message(id, method, params);
            default -> throw new RpcError(400, INVALID_REQUEST, "The params must be an object");
        };
    }

    /** Fails when the message names no version we know, or two different ones. */
    private static boolean usesCurrentVersion(Headers headers, Message message) throws RpcError {
        var header = headers.getFirst("MCP-Protocol-Version");
        var version = message.meta("protocolVersion");
        boolean isInitialize = message.method.equals("initialize");
        if (version == null && (isInitialize || header == null || OLDER.contains(header))) return false;
        if (version == null) throw new RpcError(400, INVALID_PARAMS, "params._meta needs " + META + "protocolVersion");
        checkHeader("MCP-Protocol-Version", header, version);
        if (!SUPPORTED.contains(header)) {
            var error = new RpcError(400, UNSUPPORTED_VERSION, "Unsupported protocol version");
            error.error.put("data", JsonCodec.object("supported", SUPPORTED, "requested", header));
            throw error;
        }
        return header.equals(CURRENT);
    }

    /** In the current version a proxy may have decided on the headers alone, so they must say what the body says. */
    private static void checkCurrentRequest(Headers headers, Message message) throws RpcError {
        checkHeader("Mcp-Method", headers.getFirst("Mcp-Method"), message.method);
        if (message.method.equals("tools/call")) {
            checkHeader("Mcp-Name", decode(headers.getFirst("Mcp-Name")), message.params.get("name"));
        }
        if (!(message.meta("clientCapabilities") instanceof Map)) {
            throw new RpcError(400, INVALID_PARAMS, "params._meta needs " + META + "clientCapabilities");
        }
    }

    private static void checkHeader(String name, String header, Object body) throws RpcError {
        if (header == null) throw new RpcError(400, HEADER_MISMATCH, "The " + name + " header is missing");
        if (!header.equals(body)) {
            throw new RpcError(400, HEADER_MISMATCH, "The " + name + " header says '" + header + "' but the body does not");
        }
    }

    /** Names that do not fit in a header arrive as =?base64?...?= */
    private static String decode(String header) throws RpcError {
        if (header == null || !header.startsWith("=?base64?") || !header.endsWith("?=")) return header;
        try {
            return new String(Base64.getDecoder().decode(header.substring(9, header.length() - 2)), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new RpcError(400, HEADER_MISMATCH, "The Mcp-Name header is not valid Base64");
        }
    }

    private Map<String, Object> currentResult(Headers headers, Message message, Optional<User> user, String ip) throws RpcError {
        checkCurrentRequest(headers, message);
        var result = switch (message.method) {
            case "server/discover" -> JsonCodec.object("supportedVersions", SUPPORTED, "capabilities", capabilities(),
                    "ttlMs", 0, "cacheScope", "private");
            case "tools/list" -> tools(user);
            case "tools/call" -> call(message.params, user, ip);
            default -> throw new RpcError(404, METHOD_NOT_FOUND, "Method not found: " + message.method);
        };
        result.put("resultType", "complete");
        result.put("_meta", JsonCodec.object(META + "serverInfo", serverInfo));
        return result;
    }

    private Map<String, Object> olderResult(Message message, Optional<User> user, String ip) throws RpcError {
        return switch (message.method) {
            case "initialize" -> {
                var wanted = String.valueOf(message.params.get("protocolVersion"));
                yield JsonCodec.object("protocolVersion", OLDER.contains(wanted) ? wanted : OLDER.getFirst(),
                        "capabilities", capabilities(), "serverInfo", serverInfo);
            }
            case "ping" -> JsonCodec.object();
            case "tools/list" -> tools(user);
            case "tools/call" -> call(message.params, user, ip);
            // Not 404, which tells these clients that their session is gone.
            default -> throw new RpcError(200, METHOD_NOT_FOUND, "Method not found: " + message.method);
        };
    }

    private static Map<String, Object> capabilities() {
        return JsonCodec.object("tools", JsonCodec.object());
    }

    /** What this caller may call. A webhook is for another server. */
    private Stream<Action> actions(Optional<User> user) {
        return blade.actions.values().stream().filter(action -> action.allows(user) && !action.isWebhook());
    }

    private Map<String, Object> tools(Optional<User> user) {
        return JsonCodec.object("tools", Stream.concat(actions(user).map(Mcp::tool), Stream.of(JOB_TOOL)).toList(),
                "ttlMs", 0, "cacheScope", "private"); // not cached, because editing the program changes them
    }

    private static Map<String, Object> tool(Action action) {
        return JsonCodec.object("name", action.tool(), "description", action.about(),
                "inputSchema", inputSchema(action),
                "annotations", JsonCodec.object("readOnlyHint", !action.write(), "destructiveHint", action.write()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> inputSchema(Action action) {
        var schema = action.fields().schema();
        if (!action.write()) return schema;
        ((Map<String, Object>) schema.get("properties")).put(KEY, JsonCodec.object("type", "string", "description",
                "A new text for new work. Send the same one again after a timeout, so that the work is not done twice."));
        if (action.isJob()) schema.put("required", Stream.concat(((List<?>) schema.get("required")).stream(), Stream.of(KEY)).toList());
        return schema;
    }

    private Map<String, Object> call(Map<?, ?> params, Optional<User> user, String ip) throws RpcError {
        var name = params.get("name");
        var action = actions(user).filter(one -> one.tool().equals(name)).findFirst();
        if (action.isEmpty() && !JOB_TOOL.get("name").equals(name)) {
            throw new RpcError(200, INVALID_PARAMS,
                    "Unknown tool: " + name + ". There is " + actions(user).map(Action::tool).collect(Collectors.joining(", "))
                            + (user.isEmpty() ? ". Nobody is signed in: sign up on the page first, or send a token." : ""));
        }
        var sent = params.get("arguments") == null ? Map.of() : params.get("arguments");
        if (!(sent instanceof Map<?, ?> map)) throw new RpcError(200, INVALID_PARAMS, "The arguments must be an object");
        var arguments = new LinkedHashMap<String, Object>();
        map.forEach((key, value) -> arguments.put((String) key, value));
        try {
            return result(action.isEmpty() ? showJob(arguments, user) : call(action.get(), arguments, user, ip));
        } catch (Problem | Database.Busy | Limit.Reached | SettingsStore.Unset | Crypto.Unreadable e) {
            return failure(e.getMessage());
        } catch (Throwable e) {
            return failure(Logs.failed(String.valueOf(name), e));
        }
    }

    private String call(Action action, Map<String, Object> arguments, Optional<User> user, String ip) throws Exception {
        var key = Optional.<String>empty();
        if (action.write() && arguments.containsKey(KEY)) {
            if (!(arguments.remove(KEY) instanceof String text)) throw new Problem("'" + KEY + "' must be text");
            key = Optional.of(text);
        }
        return switch (blade.call(action, new Call(arguments, key, user, ip))) {
            case Answer.Done(var json) -> text(action, json);
            case Answer.Responded(var response) -> responseText(response);
            case Answer.FileReply(var upload) -> upload.name() + " (" + upload.type() + ", " + upload.size() + " bytes)";
            case Answer.NotOver job -> JsonCodec.print(job.toJson()) + "\nNot over yet. Call blade_job with this job to see how it goes on.";
        };
    }

    private static String responseText(Response response) {
        var type = Bridge.responseContentType(response);
        if (type.startsWith("text/") || type.contains("xml") || type.contains("json")) {
            return new String(Bridge.responseBody(response), StandardCharsets.UTF_8);
        }
        return "HTTP " + Bridge.responseStatus(response) + (Bridge.responseHeaders(response).containsKey("Location")
                ? " -> " + Bridge.responseHeaders(response).get("Location")
                : " (" + Bridge.responseBody(response).length + " bytes)");
    }

    private String showJob(Map<String, Object> arguments, Optional<User> user) throws Exception {
        if (!(arguments.get("job") instanceof BigDecimal job) || arguments.size() != 1) throw new Problem("'job' must be the number of a job");
        return JsonCodec.print(blade.jobs.show(job.longValue(), user.orElseThrow(() -> new Problem("Sign in first"))));
    }

    private static Map<String, Object> result(String text) {
        return JsonCodec.object("content", List.of(JsonCodec.object("type", "text", "text", text)), "isError", false);
    }

    private static Map<String, Object> failure(String text) {
        var result = result(text);
        result.put("isError", true);
        return result;
    }

    /** Text goes to the model as it is, without JSON quotes; everything else stays JSON. */
    private static String text(Action action, String json) {
        if (action.result() == Types.NOTHING) return "Done";
        return json.startsWith("\"") ? (String) JsonCodec.parse(json) : json;
    }
}
