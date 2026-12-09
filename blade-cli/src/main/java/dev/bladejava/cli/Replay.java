package dev.bladejava.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;

/**
 * Inspects a recorded job from Postgres (read-only) and generates a ready-to-run JUnit 5 replay test.
 */
final class Replay {
    private static final String USAGE = "Usage: blade replay <job-id> [--db <DATABASE_URL>] [--out <file>]";
    private static final int DIAG_MAX_LEN = 240;
    private static final int CODE_MAX_STRING_LEN = 4000;
    private static final Pattern SENSITIVE_KEY = Pattern.compile(
            "(?i)(password|passwd|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|authorization|cookie|credential|credit[_-]?card|card[_-]?number|cvv|ssn)");
    private static final Pattern PACKAGE_DECL = Pattern.compile("(?m)^\\s*package\\s+([a-zA-Z_][a-zA-Z0-9_.]*)\\s*;");

    private record JobRecord(
            long id,
            String action,
            String key,
            Long person,
            String caller,
            String input,
            String state,
            String reason,
            Long asked,
            String askedRole,
            String unsetSetting,
            String hears,
            String cure,
            String task,
            Integer position,
            String result,
            Instant startedAt,
            Instant endedAt) {}

    private record StepRecord(
            int position,
            String kind,
            String name,
            String input,
            String state,
            String result,
            int tries,
            Instant begunAt) {}

    private record ModelCallRecord(
            long id,
            int stepPosition,
            Long person,
            boolean guest,
            String model,
            int inputTokens,
            int outputTokens,
            long durationMs,
            Instant createdAt) {}

    private record ModelTurn(Optional<String> text, Optional<String> action, List<Object> arguments) {}

    private Replay() {}

    static int run(String[] args) throws IOException, InterruptedException {
        Long jobId = null;
        String dbUrl = null;
        String outArg = null;
        for (int i = 0; i < args.length; i++) {
            var arg = args[i];
            if (arg.equals("--db")) {
                if (i + 1 >= args.length) throw new Main.Failure("Missing URL after --db.\n" + USAGE);
                dbUrl = args[++i];
            } else if (arg.startsWith("--db=")) {
                dbUrl = arg.substring("--db=".length());
            } else if (arg.equals("--out")) {
                if (i + 1 >= args.length) throw new Main.Failure("Missing path after --out.\n" + USAGE);
                outArg = args[++i];
            } else if (arg.startsWith("--out=")) {
                outArg = arg.substring("--out=".length());
            } else if (arg.startsWith("-")) {
                throw new Main.Failure("Unknown option for blade replay: " + arg + "\n" + USAGE);
            } else if (jobId == null) {
                try {
                    long parsed = Long.parseLong(arg);
                    if (parsed <= 0) throw new NumberFormatException();
                    jobId = parsed;
                } catch (NumberFormatException e) {
                    throw new Main.Failure("Invalid job id '" + arg + "': expected a positive integer.\n" + USAGE);
                }
            } else {
                throw new Main.Failure("Unexpected argument: " + arg + "\n" + USAGE);
            }
        }
        if (jobId == null) {
            throw new Main.Failure("Missing <job-id>.\n" + USAGE);
        }
        final long targetJobId = jobId;

        Postgres started = null;
        try {
            String jdbc;
            if (dbUrl != null && !dbUrl.isBlank()) {
                jdbc = Postgres.jdbcUrl(dbUrl);
            } else {
                var envUrl = System.getenv("DATABASE_URL");
                if (envUrl != null && !envUrl.isBlank()) {
                    jdbc = Postgres.jdbcUrl(envUrl);
                } else {
                    var data = Path.of(System.getenv().getOrDefault("BLADE_DATA", "data"));
                    var running = Postgres.runningUrl(data);
                    if (running.isPresent()) {
                        jdbc = running.get();
                    } else {
                        started = Postgres.in(data);
                        jdbc = started.start();
                    }
                }
            }

            JobRecord job;
            List<StepRecord> steps;
            List<ModelCallRecord> modelCalls;
            try (var conn = DriverManager.getConnection(jdbc)) {
                conn.setReadOnly(true);
                job = loadJob(conn, targetJobId)
                        .orElseThrow(() -> new Main.Failure("Job #" + targetJobId + " not found."));
                steps = loadSteps(conn, targetJobId);
                modelCalls = loadModelCalls(conn, targetJobId);
            } catch (SQLException e) {
                throw new Main.Failure("Database error reading job #" + targetJobId + ": " + e.getMessage());
            }

            printDiagnosis(job, steps, modelCalls);

            var groupAndMethod = splitAction(job.action());
            var group = groupAndMethod[0];
            var pkg = resolvePackage(group, outArg);
            var outPath = resolveOutputPath(job.id(), pkg, outArg);
            var className = resolveClassName(job.id(), outPath);
            var javaSource = generateTestSource(pkg, className, job, steps, modelCalls);

            var parent = outPath.toAbsolutePath().normalize().getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(outPath, javaSource, StandardCharsets.UTF_8);

            IO.println("");
            IO.println("Generated replay test: " + outPath);
            IO.println("Run ./blade check to reproduce the failure.");
            return 0;
        } finally {
            if (started != null) started.stop();
        }
    }

    // ---- Read-only database queries

    private static Optional<JobRecord> loadJob(Connection conn, long jobId) throws SQLException {
        var sql = """
                select id, action, key, person, caller, input, state, reason, asked, asked_role,
                       unset_setting, hears, cure, task, position, result, started_at, ended_at
                from blade_job where id = ?""";
        try (var ps = conn.prepareStatement(sql)) {
            ps.setLong(1, jobId);
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                return Optional.of(new JobRecord(
                        rs.getLong("id"),
                        rs.getString("action"),
                        rs.getString("key"),
                        nullableLong(rs.getObject("person")),
                        rs.getString("caller"),
                        rs.getString("input"),
                        rs.getString("state"),
                        rs.getString("reason"),
                        nullableLong(rs.getObject("asked")),
                        rs.getString("asked_role"),
                        rs.getString("unset_setting"),
                        rs.getString("hears"),
                        rs.getString("cure"),
                        rs.getString("task"),
                        nullableInt(rs.getObject("position")),
                        rs.getString("result"),
                        toInstant(rs.getTimestamp("started_at")),
                        toInstant(rs.getTimestamp("ended_at"))));
            }
        }
    }

    private static List<StepRecord> loadSteps(Connection conn, long jobId) throws SQLException {
        var sql = """
                select position, kind, name, input, state, result, tries, begun_at
                from blade_step where job = ? order by position""";
        var steps = new ArrayList<StepRecord>();
        try (var ps = conn.prepareStatement(sql)) {
            ps.setLong(1, jobId);
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    steps.add(new StepRecord(
                            rs.getInt("position"),
                            rs.getString("kind"),
                            rs.getString("name"),
                            rs.getString("input"),
                            rs.getString("state"),
                            rs.getString("result"),
                            rs.getInt("tries"),
                            toInstant(rs.getTimestamp("begun_at"))));
                }
            }
        }
        return steps;
    }

    private static List<ModelCallRecord> loadModelCalls(Connection conn, long jobId) throws SQLException {
        var sql = """
                select id, step_position, person, guest, model, input_tokens, output_tokens, duration_ms, created_at
                from blade_model_call where job = ? order by step_position, id""";
        var calls = new ArrayList<ModelCallRecord>();
        try (var ps = conn.prepareStatement(sql)) {
            ps.setLong(1, jobId);
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    calls.add(new ModelCallRecord(
                            rs.getLong("id"),
                            rs.getInt("step_position"),
                            nullableLong(rs.getObject("person")),
                            rs.getBoolean("guest"),
                            rs.getString("model"),
                            rs.getInt("input_tokens"),
                            rs.getInt("output_tokens"),
                            rs.getLong("duration_ms"),
                            toInstant(rs.getTimestamp("created_at"))));
                }
            }
        } catch (SQLException e) {
            if ("42P01".equals(e.getSQLState())) return List.of();
            throw e;
        }
        return calls;
    }

    private static Long nullableLong(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private static Integer nullableInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    // ---- Terminal diagnosis

    private static void printDiagnosis(JobRecord job, List<StepRecord> steps, List<ModelCallRecord> modelCalls) {
        IO.println("=== Blade Job Replay: #" + job.id() + " ===");
        IO.println("Action:   " + job.action());
        IO.println("State:    " + job.state());
        IO.println("Key:      " + safeOneLine(job.key(), DIAG_MAX_LEN));
        IO.println("Caller:   " + formatCaller(job));
        if (job.startedAt() != null) IO.println("Started:  " + job.startedAt());
        if (job.endedAt() != null) IO.println("Ended:    " + job.endedAt());
        if (job.reason() != null && !job.reason().isBlank()) {
            IO.println("Reason:   " + safeOneLine(job.reason(), DIAG_MAX_LEN));
        }
        if (job.cure() != null) IO.println("Cure:     " + job.cure());
        if (job.task() != null) IO.println("Task:     " + job.task());
        if (job.unsetSetting() != null) IO.println("Setting:  " + job.unsetSetting() + " (unset)");
        if (job.input() == null || job.input().isEmpty()) {
            IO.println("Input:    (forgotten or empty)");
        } else {
            IO.println("Input:    " + formatJsonForDisplay(job.input(), DIAG_MAX_LEN));
        }
        if (job.result() != null && !job.result().isBlank()) {
            var label = "FAILED".equals(job.state()) ? "Error:    " : "Result:   ";
            IO.println(label + formatResultOrProblem(job.result(), DIAG_MAX_LEN));
        }

        IO.println("");
        IO.println("Steps (" + steps.size() + "):");
        if (steps.isEmpty()) {
            IO.println("  (none recorded)");
        }
        for (var step : steps) {
            var header = "  [" + step.position() + "] " + step.kind() + " " + safeOneLine(step.name(), 80)
                    + " [" + step.state() + "]";
            if (step.tries() > 0) header += " tries=" + step.tries();
            IO.println(header);
            if (step.input() != null && !step.input().isBlank()) {
                IO.println("      in:  " + formatJsonForDisplay(step.input(), DIAG_MAX_LEN));
            }
            if (step.result() != null && !step.result().isBlank()) {
                var outLabel = "PROBLEM".equals(step.state()) ? "      err: " : "      out: ";
                IO.println(outLabel + formatResultOrProblem(step.result(), DIAG_MAX_LEN));
            }
        }

        if (!modelCalls.isEmpty()) {
            long totalIn = 0;
            long totalOut = 0;
            long totalMs = 0;
            for (var c : modelCalls) {
                totalIn += c.inputTokens();
                totalOut += c.outputTokens();
                totalMs += c.durationMs();
            }
            IO.println("");
            IO.println("Model calls (" + modelCalls.size() + ", tokens: " + totalIn + " in + " + totalOut
                    + " out = " + (totalIn + totalOut) + ", total: " + totalMs + " ms):");
            for (var c : modelCalls) {
                IO.println("  step #" + c.stepPosition() + "  " + c.model()
                        + "  in=" + c.inputTokens() + " out=" + c.outputTokens()
                        + "  " + c.durationMs() + "ms");
            }
        }
    }

    private static String formatCaller(JobRecord job) {
        if (job.caller() == null || job.caller().isBlank()) {
            return job.person() == null ? "(system / none)" : "user #" + job.person();
        }
        var parsed = MiniJson.tryParse(job.caller());
        if (parsed instanceof Map<?, ?> map) {
            var name = map.get("name") instanceof String s && !s.isBlank() ? s : "user";
            var id = map.get("id");
            var email = map.get("email") instanceof String s && !s.isBlank() ? s : null;
            var guest = Boolean.TRUE.equals(map.get("guest"));
            var sb = new StringBuilder(name);
            var details = new ArrayList<String>();
            if (id != null) details.add("id=" + id);
            if (email != null) details.add("email=" + email);
            if (guest) details.add("guest");
            if (!details.isEmpty()) sb.append(" (").append(String.join(", ", details)).append(")");
            return sb.toString();
        }
        return safeOneLine(job.caller(), 120);
    }

    private static String formatResultOrProblem(String raw, int maxLen) {
        var parsed = MiniJson.tryParse(raw);
        if (parsed instanceof Map<?, ?> map && map.containsKey("status") && map.containsKey("message")) {
            var code = map.get("code") != null ? String.valueOf(map.get("code")) : "problem";
            var msg = String.valueOf(map.get("message"));
            var field = map.get("field") != null ? " field=" + map.get("field") : "";
            return "Problem(" + map.get("status") + " " + code + field + "): " + safeOneLine(msg, maxLen);
        }
        return formatJsonForDisplay(raw, maxLen);
    }

    private static String formatJsonForDisplay(String raw, int maxLen) {
        var parsed = MiniJson.tryParse(raw);
        var sanitized = parsed != null ? MiniJson.stringify(redact(parsed, DIAG_MAX_LEN)) : raw;
        return safeOneLine(sanitized, maxLen);
    }

    // ---- JUnit 5 replay test generation

    private static String generateTestSource(
            String pkg,
            String className,
            JobRecord job,
            List<StepRecord> steps,
            List<ModelCallRecord> modelCalls) {
        var groupAndMethod = splitAction(job.action());
        var group = groupAndMethod[0];
        var method = groupAndMethod[1];
        var actionClass = capitalize(group);
        var modelTurns = extractModelTurns(group, steps);
        var approvals = extractApprovals(steps);
        var callerName = extractCallerName(job);
        var sanitizedInput = sanitizeInputJson(job.input());

        boolean hasModelTurns = !modelTurns.isEmpty();
        boolean needsMap = modelTurns.stream().anyMatch(t -> usesTypeInArgs(t.arguments(), Map.class));
        boolean needsList = modelTurns.stream().anyMatch(t -> usesTypeInArgs(t.arguments(), List.class));

        var sb = new StringBuilder();
        if (!pkg.isEmpty()) {
            sb.append("package ").append(pkg).append(";\n\n");
        }
        sb.append("import dev.bladejava.Blade;\n");
        if (hasModelTurns) sb.append("import dev.bladejava.Model;\n");
        sb.append("import java.net.URI;\n");
        sb.append("import java.net.http.HttpClient;\n");
        sb.append("import java.net.http.HttpRequest;\n");
        sb.append("import java.net.http.HttpResponse;\n");
        sb.append("import java.nio.charset.StandardCharsets;\n");
        sb.append("import java.time.Duration;\n");
        if (needsList) sb.append("import java.util.List;\n");
        if (needsMap) sb.append("import java.util.Map;\n");
        sb.append("import java.util.regex.Pattern;\n");
        sb.append("import org.junit.jupiter.api.Test;\n\n");
        sb.append("import static org.junit.jupiter.api.Assertions.assertTrue;\n\n");

        sb.append("/**\n");
        sb.append(" * Replay test generated from job #").append(job.id())
                .append(" (").append(commentSafe(job.action())).append(", state=").append(commentSafe(job.state())).append(").\n");
        sb.append(" * 运行 ./blade check 复现故障，修好代码后再删或保留此回归测试。\n");
        sb.append(" * Run ./blade check to reproduce the failure; after fixing the code, remove or keep this regression test.\n");
        if (job.reason() != null && !job.reason().isBlank()) {
            sb.append(" *\n");
            sb.append(" * Original reason: ").append(commentSafe(safeOneLine(job.reason(), 300))).append("\n");
        }
        if (job.result() != null && !job.result().isBlank()) {
            sb.append(" * Original ").append("FAILED".equals(job.state()) ? "error" : "result").append(": ")
                    .append(commentSafe(formatResultOrProblem(job.result(), 300))).append("\n");
        }
        if (!steps.isEmpty()) {
            sb.append(" *\n");
            sb.append(" * Recorded steps:\n");
            for (var step : steps) {
                sb.append(" *   [").append(step.position()).append("] ")
                        .append(commentSafe(step.kind())).append(" ")
                        .append(commentSafe(safeOneLine(step.name(), 80)))
                        .append(" [").append(commentSafe(step.state())).append("]");
                if (step.tries() > 0) sb.append(" tries=").append(step.tries());
                sb.append("\n");
            }
        }
        if (!modelCalls.isEmpty()) {
            long totalIn = modelCalls.stream().mapToLong(ModelCallRecord::inputTokens).sum();
            long totalOut = modelCalls.stream().mapToLong(ModelCallRecord::outputTokens).sum();
            long totalMs = modelCalls.stream().mapToLong(ModelCallRecord::durationMs).sum();
            sb.append(" * Recorded model calls: ").append(modelCalls.size())
                    .append(" (").append(totalIn).append(" in / ").append(totalOut)
                    .append(" out tokens, ").append(totalMs).append(" ms)\n");
        }
        sb.append(" */\n");
        sb.append("class ").append(className).append(" {\n");
        sb.append("    private static final Pattern JOB_ID = Pattern.compile(\"\\\"job\\\"\\\\s*:\\\\s*(\\\\d+)\");\n\n");

        sb.append("    @Test\n");
        sb.append("    void replaysJob").append(job.id()).append("() throws Exception {\n");
        if (hasModelTurns) {
            sb.append("        var model = Model.of(\n");
            for (int i = 0; i < modelTurns.size(); i++) {
                sb.append("                ").append(renderModelTurn(modelTurns.get(i)));
                sb.append(i + 1 < modelTurns.size() ? ",\n" : "\n");
            }
            sb.append("        );\n");
            sb.append("        try (var blade = Blade.run(model)) {\n");
        } else {
            sb.append("        try (var blade = Blade.run()) {\n");
        }
        sb.append("            var token = blade.signIn(").append(javaString(callerName)).append(");\n");
        sb.append("            var inputJson = ").append(javaString(sanitizedInput)).append(";\n");
        sb.append("            // Direct Java call alternative: blade.as(token).call(")
                .append(commentSafe(actionClass)).append("::").append(commentSafe(method)).append(", ...);\n");
        sb.append("            var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();\n");
        sb.append("            var request = HttpRequest.newBuilder(\n");
        sb.append("                            URI.create(\"http://127.0.0.1:\" + blade.port() + ")
                .append(javaString("/api/" + group + "/" + method)).append("))\n");
        sb.append("                    .header(\"Content-Type\", \"application/json\")\n");
        sb.append("                    .header(\"Authorization\", \"Bearer \" + token)\n");
        sb.append("                    .header(\"Idempotency-Key\", ").append(javaString("replay-job-" + job.id())).append(")\n");
        sb.append("                    .POST(HttpRequest.BodyPublishers.ofString(inputJson, StandardCharsets.UTF_8))\n");
        sb.append("                    .build();\n");
        sb.append("            var response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));\n");
        sb.append("            assertTrue(response.statusCode() < 400,\n");
        sb.append("                    \"Action ").append(javaEscape(job.action()))
                .append(" failed with HTTP \" + response.statusCode() + \": \" + response.body());\n\n");

        sb.append("            if (response.statusCode() == 202) {\n");
        sb.append("                var matcher = JOB_ID.matcher(response.body());\n");
        sb.append("                assertTrue(matcher.find(), \"Expected job id in 202 response: \" + response.body());\n");
        sb.append("                var replayedJobId = matcher.group(1);\n");
        if (!approvals.isEmpty()) {
            sb.append("                // Recorded job.ask(...) answer(s) from the original run:\n");
            for (var ans : approvals) {
                sb.append("                blade.answer(").append(ans).append(");\n");
            }
        }
        sb.append("                var snapshot = awaitFinished(http, blade.port(), token, replayedJobId);\n");
        sb.append("                assertTrue(snapshot.contains(\"\\\"state\\\":\\\"done\\\"\"),\n");
        sb.append("                        \"Expected replayed job to finish cleanly, got: \" + snapshot);\n");
        sb.append("            }\n");
        sb.append("            // TODO: add domain assertions verifying the fix for ")
                .append(commentSafe(job.action())).append(".\n");
        sb.append("        }\n");
        sb.append("    }\n\n");

        sb.append("    private static String awaitFinished(HttpClient http, int port, String token, String jobId) throws Exception {\n");
        sb.append("        var deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();\n");
        sb.append("        var last = \"\";\n");
        sb.append("        while (System.nanoTime() < deadline) {\n");
        sb.append("            var req = HttpRequest.newBuilder(URI.create(\"http://127.0.0.1:\" + port + \"/api/blade/jobs/\" + jobId))\n");
        sb.append("                    .header(\"Authorization\", \"Bearer \" + token)\n");
        sb.append("                    .GET()\n");
        sb.append("                    .build();\n");
        sb.append("            var res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));\n");
        sb.append("            last = res.body();\n");
        sb.append("            if (last.contains(\"\\\"state\\\":\\\"done\\\"\")\n");
        sb.append("                    || last.contains(\"\\\"state\\\":\\\"failed\\\"\")\n");
        sb.append("                    || last.contains(\"\\\"state\\\":\\\"stuck\\\"\")) {\n");
        sb.append("                return last;\n");
        sb.append("            }\n");
        sb.append("            Thread.sleep(50);\n");
        sb.append("        }\n");
        sb.append("        return last;\n");
        sb.append("    }\n");
        sb.append("}\n");
        return sb.toString();
    }

    private static List<ModelTurn> extractModelTurns(String jobGroup, List<StepRecord> steps) {
        var turns = new ArrayList<ModelTurn>();
        for (var step : steps) {
            if (!"RETRY".equals(step.kind()) || !"think".equals(step.name())) continue;
            if (!"DONE".equals(step.state()) || step.result() == null || step.result().isBlank()) continue;
            var parsed = MiniJson.tryParse(step.result());
            if (!(parsed instanceof Map<?, ?> map)) continue;
            var toolCalls = map.get("toolCalls");
            if (toolCalls instanceof List<?> calls && !calls.isEmpty()) {
                for (var item : calls) {
                    if (!(item instanceof Map<?, ?> tc)) continue;
                    var rawName = tc.get("name") instanceof String s ? s : "";
                    var actionName = toolNameToAction(jobGroup, rawName);
                    var argsList = new ArrayList<Object>();
                    if (tc.get("arguments") instanceof Map<?, ?> rawArgs && !rawArgs.isEmpty()) {
                        var safeArgs = redact(rawArgs, CODE_MAX_STRING_LEN);
                        if (safeArgs instanceof Map<?, ?> cleaned) {
                            argsList.addAll(cleaned.values());
                        }
                    }
                    turns.add(new ModelTurn(Optional.empty(), Optional.of(actionName), argsList));
                }
            } else if (map.get("text") instanceof String text) {
                turns.add(new ModelTurn(Optional.of(truncate(text, CODE_MAX_STRING_LEN)), Optional.empty(), List.of()));
            }
        }
        return turns;
    }

    private static String toolNameToAction(String jobGroup, String toolName) {
        var prefix = jobGroup + "_";
        if (toolName.startsWith(prefix) && toolName.length() > prefix.length()) {
            return toolName.substring(prefix.length());
        }
        int idx = toolName.indexOf('_');
        return idx > 0 && idx + 1 < toolName.length()
                ? toolName.substring(0, idx) + "." + toolName.substring(idx + 1)
                : toolName;
    }

    private static List<Boolean> extractApprovals(List<StepRecord> steps) {
        var answers = new ArrayList<Boolean>();
        for (var step : steps) {
            if ("ASK".equals(step.kind()) && "DONE".equals(step.state()) && step.result() != null) {
                var r = step.result().strip();
                if ("true".equals(r) || "false".equals(r)) {
                    answers.add(Boolean.valueOf(r));
                }
            }
        }
        return answers;
    }

    private static String extractCallerName(JobRecord job) {
        if (job.caller() != null && !job.caller().isBlank()) {
            var parsed = MiniJson.tryParse(job.caller());
            if (parsed instanceof Map<?, ?> map && map.get("name") instanceof String s && !s.isBlank()) {
                return truncate(s, 80);
            }
        }
        return "ReplayUser";
    }

    private static String sanitizeInputJson(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) return "{}";
        var parsed = MiniJson.tryParse(rawInput);
        if (parsed == null) return "{}";
        return MiniJson.stringify(redact(parsed, CODE_MAX_STRING_LEN));
    }

    private static String renderModelTurn(ModelTurn turn) {
        if (turn.text().isPresent()) {
            return "Model.says(" + javaString(turn.text().get()) + ")";
        }
        var sb = new StringBuilder("Model.calls(").append(javaString(turn.action().orElse("")));
        for (var arg : turn.arguments()) {
            sb.append(", ").append(javaLiteral(arg));
        }
        sb.append(")");
        return sb.toString();
    }

    private static String javaLiteral(Object value) {
        if (value == null) return "(Object) null";
        if (value instanceof String s) return javaString(s);
        if (value instanceof Boolean b) return b.toString();
        if (value instanceof Long l) return l + "L";
        if (value instanceof Number n) return n.toString();
        if (value instanceof List<?> list) {
            var parts = new ArrayList<String>(list.size());
            for (var item : list) parts.add(javaLiteral(item));
            return "List.of(" + String.join(", ", parts) + ")";
        }
        if (value instanceof Map<?, ?> map) {
            var parts = new ArrayList<String>(map.size());
            for (var entry : map.entrySet()) {
                parts.add("Map.entry(" + javaString(String.valueOf(entry.getKey())) + ", " + javaLiteral(entry.getValue()) + ")");
            }
            return "Map.ofEntries(" + String.join(", ", parts) + ")";
        }
        return javaString(String.valueOf(value));
    }

    private static boolean usesTypeInArgs(List<Object> args, Class<?> target) {
        for (var arg : args) {
            if (usesType(arg, target)) return true;
        }
        return false;
    }

    private static boolean usesType(Object value, Class<?> target) {
        if (value == null) return false;
        if (target.isInstance(value)) return true;
        if (value instanceof List<?> list) {
            for (var item : list) {
                if (usesType(item, target)) return true;
            }
        } else if (value instanceof Map<?, ?> map) {
            for (var v : map.values()) {
                if (usesType(v, target)) return true;
            }
        }
        return false;
    }

    // ---- Paths, packages & identifiers

    private static String[] splitAction(String action) {
        if (action == null || action.isBlank()) return new String[] {"app", "run"};
        int dot = action.indexOf('.');
        if (dot <= 0 || dot + 1 >= action.length()) return new String[] {"app", action};
        return new String[] {action.substring(0, dot), action.substring(dot + 1)};
    }

    private static String resolvePackage(String group, String outArg) {
        if (outArg != null && !outArg.isBlank()) {
            var normalized = Path.of(outArg).normalize().toString().replace('\\', '/');
            var marker = "src/test/java/";
            int idx = normalized.indexOf(marker);
            if (idx >= 0) {
                var rest = normalized.substring(idx + marker.length());
                int slash = rest.lastIndexOf('/');
                if (slash > 0) {
                    var candidate = rest.substring(0, slash).replace('/', '.');
                    if (isValidPackage(candidate)) return candidate;
                }
            }
        }
        var detected = detectProjectPackage(group);
        if (detected.isPresent()) return detected.get();
        return sanitizePackageSegment(group);
    }

    private static Optional<String> detectProjectPackage(String group) {
        var mainJava = Path.of("src", "main", "java");
        if (!Files.isDirectory(mainJava)) return Optional.empty();
        Optional<String> fallback = Optional.empty();
        try (var stream = Files.walk(mainJava)) {
            var javaFiles = stream.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java")).sorted().toList();
            for (var file : javaFiles) {
                var stem = file.getFileName().toString().replaceFirst("\\.java$", "");
                var pkg = readPackageDecl(file);
                if (pkg.isPresent()) {
                    if (fallback.isEmpty()) fallback = pkg;
                    if (stem.equalsIgnoreCase(group)) return pkg;
                }
            }
        } catch (IOException e) {
            return Optional.empty();
        }
        return fallback;
    }

    private static Optional<String> readPackageDecl(Path javaFile) {
        try {
            var content = Files.readString(javaFile, StandardCharsets.UTF_8);
            var matcher = PACKAGE_DECL.matcher(content);
            if (matcher.find()) {
                var pkg = matcher.group(1);
                if (isValidPackage(pkg)) return Optional.of(pkg);
            }
        } catch (IOException e) {
            // ignore unreadable file
        }
        return Optional.empty();
    }

    private static Path resolveOutputPath(long jobId, String pkg, String outArg) {
        if (outArg != null && !outArg.isBlank()) {
            return Path.of(outArg);
        }
        var relPkg = pkg.isEmpty() ? Path.of("") : Path.of(pkg.replace('.', '/'));
        return Path.of("src", "test", "java").resolve(relPkg).resolve("ReplayJob" + jobId + "Test.java");
    }

    private static String resolveClassName(long jobId, Path outPath) {
        var fileName = outPath.getFileName().toString();
        if (fileName.endsWith(".java")) {
            var stem = fileName.substring(0, fileName.length() - ".java".length());
            if (SourceVersion.isIdentifier(stem) && !SourceVersion.isKeyword(stem)) {
                return stem;
            }
        }
        return "ReplayJob" + jobId + "Test";
    }

    private static boolean isValidPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        for (var seg : pkg.split("\\.", -1)) {
            if (!SourceVersion.isIdentifier(seg) || SourceVersion.isKeyword(seg)) return false;
        }
        return true;
    }

    private static String sanitizePackageSegment(String raw) {
        var cleaned = raw == null ? "" : raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
        if (cleaned.isEmpty() || !Character.isJavaIdentifierStart(cleaned.charAt(0))) {
            cleaned = "replay_" + cleaned;
        }
        if (SourceVersion.isKeyword(cleaned)) cleaned = cleaned + "_pkg";
        return cleaned;
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return "App";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ---- Sanitization & escaping

    private static Object redact(Object value, int maxStringLen) {
        if (value == null) return null;
        if (value instanceof String s) return truncate(s, maxStringLen);
        if (value instanceof List<?> list) {
            var out = new ArrayList<Object>(list.size());
            for (var item : list) out.add(redact(item, maxStringLen));
            return out;
        }
        if (value instanceof Map<?, ?> map) {
            var out = new LinkedHashMap<String, Object>();
            for (var entry : map.entrySet()) {
                var key = String.valueOf(entry.getKey());
                if (SENSITIVE_KEY.matcher(key).find()) {
                    out.put(key, "[REDACTED]");
                } else {
                    out.put(key, redact(entry.getValue(), maxStringLen));
                }
            }
            return out;
        }
        return value;
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) return text;
        int extra = text.length() - maxLen;
        return text.substring(0, maxLen) + "... [truncated " + extra + " chars]";
    }

    private static String safeOneLine(String text, int maxLen) {
        if (text == null) return "";
        var flat = text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').strip();
        return truncate(flat, maxLen);
    }

    private static String commentSafe(String text) {
        if (text == null) return "";
        return text.replace("*/", "* /").replace('\r', ' ').replace('\n', ' ');
    }

    private static String javaString(String text) {
        return "\"" + javaEscape(text) + "\"";
    }

    private static String javaEscape(String text) {
        if (text == null) return "";
        var sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    // ---- Minimal zero-dependency JSON parser & printer (for blade-cli)

    private static final class MiniJson {
        private final String src;
        private int pos;

        private MiniJson(String src) {
            this.src = src;
        }

        static Object tryParse(String text) {
            if (text == null || text.isBlank()) return null;
            try {
                var parser = new MiniJson(text);
                var value = parser.parseValue();
                parser.skipWs();
                return parser.pos == parser.src.length() ? value : null;
            } catch (RuntimeException e) {
                return null;
            }
        }

        static String stringify(Object value) {
            var sb = new StringBuilder();
            write(value, sb);
            return sb.toString();
        }

        private static void write(Object value, StringBuilder sb) {
            if (value == null) {
                sb.append("null");
            } else if (value instanceof String s) {
                sb.append('"');
                for (int i = 0; i < s.length(); i++) {
                    char c = s.charAt(i);
                    switch (c) {
                        case '\\' -> sb.append("\\\\");
                        case '"' -> sb.append("\\\"");
                        case '\n' -> sb.append("\\n");
                        case '\r' -> sb.append("\\r");
                        case '\t' -> sb.append("\\t");
                        case '\b' -> sb.append("\\b");
                        case '\f' -> sb.append("\\f");
                        default -> {
                            if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                            else sb.append(c);
                        }
                    }
                }
                sb.append('"');
            } else if (value instanceof Number || value instanceof Boolean) {
                sb.append(value);
            } else if (value instanceof List<?> list) {
                sb.append('[');
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) sb.append(',');
                    write(list.get(i), sb);
                }
                sb.append(']');
            } else if (value instanceof Map<?, ?> map) {
                sb.append('{');
                boolean first = true;
                for (var entry : map.entrySet()) {
                    if (!first) sb.append(',');
                    first = false;
                    write(String.valueOf(entry.getKey()), sb);
                    sb.append(':');
                    write(entry.getValue(), sb);
                }
                sb.append('}');
            } else {
                write(String.valueOf(value), sb);
            }
        }

        private Object parseValue() {
            skipWs();
            if (pos >= src.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            return switch (src.charAt(pos)) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> expectLiteral("true", Boolean.TRUE);
                case 'f' -> expectLiteral("false", Boolean.FALSE);
                case 'n' -> expectLiteral("null", null);
                default -> parseNumber();
            };
        }

        private Map<String, Object> parseObject() {
            pos++; // '{'
            var map = new LinkedHashMap<String, Object>();
            skipWs();
            if (pos < src.length() && src.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                if (pos >= src.length() || src.charAt(pos) != '"') throw new IllegalArgumentException("Expected key");
                var key = parseString();
                skipWs();
                if (pos >= src.length() || src.charAt(pos) != ':') throw new IllegalArgumentException("Expected ':'");
                pos++;
                map.put(key, parseValue());
                skipWs();
                if (pos >= src.length()) throw new IllegalArgumentException("Unterminated object");
                char c = src.charAt(pos++);
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or '}'");
            }
        }

        private List<Object> parseArray() {
            pos++; // '['
            var list = new ArrayList<Object>();
            skipWs();
            if (pos < src.length() && src.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (pos >= src.length()) throw new IllegalArgumentException("Unterminated array");
                char c = src.charAt(pos++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or ']'");
            }
        }

        private String parseString() {
            pos++; // '"'
            var sb = new StringBuilder();
            while (pos < src.length()) {
                char c = src.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= src.length()) throw new IllegalArgumentException("Unterminated escape");
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > src.length()) throw new IllegalArgumentException("Bad unicode escape");
                            sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> throw new IllegalArgumentException("Unknown escape: \\" + esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }

        private Object expectLiteral(String word, Object value) {
            if (!src.startsWith(word, pos)) throw new IllegalArgumentException("Expected " + word);
            pos += word.length();
            return value;
        }

        private Number parseNumber() {
            int start = pos;
            if (pos < src.length() && src.charAt(pos) == '-') pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            boolean decimal = false;
            if (pos < src.length() && src.charAt(pos) == '.') {
                decimal = true;
                pos++;
                while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            }
            if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                decimal = true;
                pos++;
                if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
                while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            }
            var token = src.substring(start, pos);
            if (token.isEmpty()) throw new IllegalArgumentException("Expected number");
            if (decimal) return Double.parseDouble(token);
            return Long.parseLong(token);
        }

        private void skipWs() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }
    }
}
