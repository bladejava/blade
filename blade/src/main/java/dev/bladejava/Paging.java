package dev.bladejava;

import java.util.Optional;

/**
 * Which part of a list the caller wants. An action that takes it is sent {@code page} and {@code size} when it returns a
 * {@link Page}, and {@code after} and {@code size} when it returns a {@link Slice}. Without them it is the first 20.
 */
public final class Paging {
    static final int MAX_SIZE = 100;

    final int page;
    final int size;
    final Optional<String> after;

    Paging(int page, int size, Optional<String> after) {
        if (page < 1) throw Problem.at("page", "Pages start at 1, not " + page);
        if (size < 1 || size > MAX_SIZE) throw Problem.at("size", "A page holds 1 to " + MAX_SIZE + " rows, not " + size);
        this.page = page;
        this.size = size;
        this.after = after;
    }

    /** Page {@code page} of {@code size} rows, from 1; page 1 is also where {@link Db#after} starts. For tests. */
    public static Paging page(int page, int size) {
        return new Paging(page, size, Optional.empty());
    }

    /** The {@code size} rows after the cursor that {@link Slice#next} gave. For tests. */
    public static Paging after(String next, int size) {
        return new Paging(1, size, Optional.of(next));
    }
}
