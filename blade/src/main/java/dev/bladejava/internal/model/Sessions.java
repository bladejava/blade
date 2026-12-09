package dev.bladejava.internal.model;

/**
 * Scoped session marker bound by HTTP only while invoking an {@link InPerson} action with a login session.
 * Stored as {@code Object} so {@code internal.model} does not depend on {@code internal.run.Users}.
 */
public final class Sessions {
    public static final ScopedValue<Object> CURRENT = ScopedValue.newInstance();

    private Sessions() {}
}
