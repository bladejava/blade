package dev.bladejava;

import dev.bladejava.internal.spi.Engine;
import java.util.Objects;

/** JSON for other services. As the type of a parameter, a field or a result it is any JSON, kept as it is. */
public final class Json {
    private final Object tree;

    Json(Object tree) {
        this.tree = tree;
    }

    Object tree() {
        return tree;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Json json && Objects.equals(tree, json.tree);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(tree);
    }

    /** The JSON text. */
    @Override
    public String toString() {
        return Engine.get().jsonPrint(tree);
    }

    /** The text for a record, a List, a Map with text as keys, or a single value. */
    public static String write(Object value) {
        return Engine.get().jsonWrite(value);
    }

    /** Fields that the record does not have are ignored. One that is missing is a Problem, unless it is Optional. */
    public static <T> T read(String text, Class<T> type) {
        return Engine.get().jsonRead(text, type);
    }
}
