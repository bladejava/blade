package dev.bladejava.internal.model;

import dev.bladejava.Problem;
import dev.bladejava.internal.spi.Access;
import java.util.Map;
import java.util.Optional;

/** Internal serialization and construction helpers for {@link Problem}. */
public final class Problems {
    private Problems() {}

    public static Problem of(String message, Optional<String> field) {
        return (Problem) Access.get().newProblem(400, "invalid", message, field);
    }

    public static Problem of(int status, String code, String message, Optional<String> field) {
        return (Problem) Access.get().newProblem(status, code, message, field);
    }

    public static int status(Problem problem) {
        return Access.get().problemStatus(problem);
    }

    public static String code(Problem problem) {
        return Access.get().problemCode(problem);
    }

    public static Optional<String> field(Problem problem) {
        return Access.get().problemField(problem);
    }

    public static Map<String, Object> body(Problem problem) {
        var json = JsonCodec.object("error", problem.getMessage(), "code", code(problem));
        field(problem).ifPresent(f -> json.put("field", f));
        return json;
    }

    public static String record(Problem problem) {
        var json = body(problem);
        json.put("status", status(problem));
        return JsonCodec.print(json);
    }

    public static Problem read(String record) {
        var json = (Map<?, ?>) JsonCodec.parse(record);
        return of(((Number) json.get("status")).intValue(), (String) json.get("code"), (String) json.get("error"),
                Optional.ofNullable((String) json.get("field")));
    }

    public static Map<String, Object> shown(String record) {
        return body(read(record));
    }
}
