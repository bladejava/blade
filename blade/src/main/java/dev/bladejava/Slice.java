package dev.bladejava;

import java.util.List;
import java.util.Optional;

/** Rows from {@link Db#after}, and the cursor of the rows after them, empty at the end. */
public record Slice<T>(List<T> items, Optional<String> next) {}
