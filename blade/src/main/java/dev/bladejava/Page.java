package dev.bladejava;

import java.util.List;

/** One page of a list from {@link Db#page}: its items, how many there are in all, which page this is and how many a page holds. */
public record Page<T>(List<T> items, long total, int page, int size) {}
