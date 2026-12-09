package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Blade;
import dev.bladejava.Job;
import dev.bladejava.Model;
import dev.bladejava.Problem;
import dev.bladejava.User;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Types;

import dev.bladejava.internal.run.LlmClient.Message;
import dev.bladejava.internal.run.LlmClient.Result;
import dev.bladejava.internal.run.LlmClient.ToolCall;
import dev.bladejava.internal.run.LlmClient.ToolSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Orchestrates {@code job.think(...)}, persisting every model call as a {@code retry} step,
 * streaming text via {@link Job#show}, recording token usage in {@code blade_model_call},
 * enforcing {@code MODEL_TOKENS_PER_DAY}, and executing tool actions with caller permissions.
 */
public final class Think {
    public static final int MAX_CALLS = 50;

    private Think() {}

    public static String loadSystemPrompt(Action jobAction, Class<?> returnType) {
        String resource = "think/" + jobAction.name().replace('.', '/') + ".md";
        String base = readResource(jobAction.method().getDeclaringClass().getClassLoader(), resource);
        if (base == null) {
            base = readResource(Thread.currentThread().getContextClassLoader(), resource);
        }
        var out = new StringBuilder();
        if (base != null && !base.isBlank()) out.append(base.strip());
        if (returnType != String.class) {
            if (!out.isEmpty()) out.append("\n\n");
            var schema = Types.kindOf(returnType) instanceof Types.RecordOf rec
                    ? rec.fields().schema()
                    : JsonCodec.object("type", returnType.getSimpleName());
            out.append("Respond ONLY with valid JSON matching this schema (no markdown code fences or commentary): ")
                    .append(JsonCodec.print(schema));
        }
        return out.toString();
    }

    private static String readResource(ClassLoader loader, String path) {
        if (loader == null) return null;
        try (var in = loader.getResourceAsStream(path)) {
            if (in == null) return null;
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    public static List<ToolSpec> toolSpecs(List<Action> tools, Optional<User> caller) {
        return tools.stream().filter(action -> action.allows(caller))
                .map(action -> new ToolSpec(action.tool(), action.about(), action.fields().schema())).toList();
    }

    /** Executes one fake Model turn in test mode. */
    public static Result runFakeModel(Model fakeModel, Jobs jobs, String group, List<Message> conversation) {
        long start = System.nanoTime();
        var turn = Bridge.nextModelTurn(fakeModel).orElseThrow(() ->
                new Problem("Model has no turn left after " + Bridge.modelTurnCount(fakeModel) + " turns."));
        int inTokens = Math.max(1, conversation.stream().mapToInt(m -> m.text().length() / 4 + 4).sum());
        if (turn.text().isPresent()) {
            String text = turn.text().get();
            Job.show(text);
            int outTokens = Math.max(1, text.length() / 4 + 1);
            long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
            return new Result(text, List.of(), "test-model", inTokens, outTokens, durationMs);
        }
        String actionName = turn.action().orElseThrow();
        var action = jobs.tool(group, actionName);
        var argsMap = action.map(one -> mapPositionalArgs(one, turn.arguments())).orElse(Map.of());
        var call = new ToolCall("call_" + Bridge.modelUsedTurns(fakeModel), action.map(Action::tool).orElse(actionName), argsMap);
        long durationMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
        return new Result("", List.of(call), "test-model", inTokens, 12, durationMs);
    }

    private static Map<String, Object> mapPositionalArgs(Action action, List<Object> positional) {
        var fields = action.fields().list();
        if (positional.size() == 1 && positional.getFirst() instanceof Map<?, ?> map && fields.size() != 1) {
            var out = new LinkedHashMap<String, Object>();
            map.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        if (positional.size() == fields.size()) {
            return action.fields().toJson(positional.toArray());
        }
        var out = new LinkedHashMap<String, Object>();
        for (int i = 0; i < Math.min(positional.size(), fields.size()); i++) {
            out.put(fields.get(i).name(), Types.toJson(fields.get(i).kind(), positional.get(i)));
        }
        return out;
    }

    public static String encodeResult(Result result) {
        var calls = new ArrayList<Map<String, Object>>();
        for (var tc : result.toolCalls()) {
            calls.add(JsonCodec.object("id", tc.id(), "name", tc.name(), "arguments", tc.arguments()));
        }
        return JsonCodec.print(JsonCodec.object(
                "text", result.text(),
                "toolCalls", calls,
                "model", result.model(),
                "inputTokens", result.inputTokens(),
                "outputTokens", result.outputTokens(),
                "durationMs", result.durationMs()));
    }

    @SuppressWarnings("unchecked")
    public static Result decodeResult(String json) {
        var map = JsonCodec.parseObject(json);
        String text = map.get("text") instanceof String s ? s : "";
        String model = map.get("model") instanceof String s ? s : "";
        int inTok = map.get("inputTokens") instanceof Number n ? n.intValue() : 0;
        int outTok = map.get("outputTokens") instanceof Number n ? n.intValue() : 0;
        long durationMs = map.get("durationMs") instanceof Number n ? n.longValue() : 0L;
        var calls = new ArrayList<ToolCall>();
        if (map.get("toolCalls") instanceof List<?> list) {
            for (var item : list) {
                if (!(item instanceof Map<?, ?> tc)) continue;
                var args = new LinkedHashMap<String, Object>();
                if (tc.get("arguments") instanceof Map<?, ?> rawArgs) {
                    rawArgs.forEach((k, v) -> args.put(String.valueOf(k), v));
                }
                calls.add(new ToolCall(String.valueOf(tc.get("id")), String.valueOf(tc.get("name")), args));
            }
        }
        return new Result(text, calls, model, inTok, outTok, durationMs);
    }

    /** Checks daily UTC token limits. Returns the next UTC midnight if exceeded, or empty if allowed. */
    public static Optional<Instant> checkDailyLimit(Database database, SettingsStore settings, Optional<User> caller) throws Exception {
        long programLimit = settings.bladeLong("modelTokensPerDay", 2_000_000L);
        long userLimit = Math.max(1L, programLimit / 10L);
        return database.statement(() -> {
            var now = Sql.list(Instant.class, "select now()").getFirst();
            var startOfDay = now.truncatedTo(ChronoUnit.DAYS);
            long total = Sql.list(Long.class, """
                    select coalesce(sum(input_tokens + output_tokens), 0)::bigint
                    from blade_model_call where created_at >= ?::timestamptz""", startOfDay.toString()).getFirst();
            if (total >= programLimit) return Optional.of(startOfDay.plus(Duration.ofDays(1)));
            if (caller.isPresent()) {
                var user = caller.get();
                if (Bridge.isGuest(user)) {
                    long guestTotal = Sql.list(Long.class, """
                            select coalesce(sum(input_tokens + output_tokens), 0)::bigint
                            from blade_model_call where guest and created_at >= ?::timestamptz""", startOfDay.toString()).getFirst();
                    if (guestTotal >= userLimit) return Optional.of(startOfDay.plus(Duration.ofDays(1)));
                } else if (!user.admin()) {
                    long userTotal = Sql.list(Long.class, """
                            select coalesce(sum(input_tokens + output_tokens), 0)::bigint
                            from blade_model_call where person = ? and created_at >= ?::timestamptz""",
                            user.id(), startOfDay.toString()).getFirst();
                    if (userTotal >= userLimit) return Optional.of(startOfDay.plus(Duration.ofDays(1)));
                }
            }
            return Optional.empty();
        });
    }

    public static void recordModelCall(Database database, long jobId, int stepPosition, Optional<User> caller, Result result) {
        try {
            database.statement(() -> Sql.run("""
                    insert into blade_model_call(job, step_position, person, guest, model, input_tokens, output_tokens, duration_ms)
                    values(?, ?, ?, ?, ?, ?, ?, ?)""",
                    jobId, stepPosition, caller.map(User::id), caller.map(Bridge::isGuest).orElse(false),
                    result.model(), result.inputTokens(), result.outputTokens(), result.durationMs()));
        } catch (Exception e) {
            Logs.LOG.log(System.Logger.Level.WARNING, "Could not record blade_model_call for job " + jobId, e);
        }
    }

    /** Parses a model's text answer into a typed Blade value (record, enum, list, scalar). */
    @SuppressWarnings("unchecked")
    public static <T> T parseAnswer(Class<T> type, String text) {
        if (type == String.class) return (T) text;
        String trimmed = text == null ? "" : text.strip();
        if (trimmed.startsWith("```")) {
            int firstNl = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstNl > 0 && lastFence > firstNl) {
                trimmed = trimmed.substring(firstNl + 1, lastFence).strip();
            }
        }
        return Types.fromForeign(type, JsonCodec.parse(trimmed));
    }
}
