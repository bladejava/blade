package dev.bladejava;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A failure the caller may read. Its message, never null, is sent to them as it is, in
 * {@code {"error": message, "code": code, "field": field}} with the status that fits it.
 */
public class Problem extends RuntimeException {
    private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9_]{0,63}");

    final transient int status;
    final transient String code;
    /** The argument that is wrong, when it is one. */
    final transient Optional<String> field;

    /** Status 400, code {@code invalid}. */
    public Problem(String message) {
        this(400, "invalid", message, Optional.empty());
    }

    Problem(int status, String code, String message, Optional<String> field) {
        super(Objects.requireNonNull(message, "message"));
        if (!CODE.matcher(code).matches()) throw new IllegalArgumentException("A code is lowercase letters, digits and '_', like slot_taken, not '" + code + "'");
        this.status = status;
        this.code = code;
        this.field = field;
    }

    /** What the argument {@code field} says is wrong: status 400, code {@code invalid}. */
    public static Problem at(String field, String message) {
        return new Problem(400, "invalid", message, Optional.of(Objects.requireNonNull(field, "field")));
    }

    /** Status 404, code {@code not_found}. */
    public static Problem notFound(String message) {
        return new Problem(404, "not_found", message, Optional.empty());
    }

    /** Status 403, code {@code forbidden}. */
    public static Problem forbidden(String message) {
        return new Problem(403, "forbidden", message, Optional.empty());
    }

    /** Status 409, code {@code conflict}, for something that changed or is taken. */
    public static Problem conflict(String message) {
        return new Problem(409, "conflict", message, Optional.empty());
    }

    /** The same problem with a code of its own, such as {@code slot_taken}, for a program to tell it apart. */
    public Problem code(String code) {
        return new Problem(status, code, getMessage(), field);
    }
}
