package dev.bladejava;

import dev.bladejava.internal.spi.Engine;

/**
 * A record that {@code implements Settings} is a form on the {@code /blade} page.
 * Changes take effect on the next call across all servers without a restart.
 */
public interface Settings {
    /** Reads the current values of this settings record. Works wherever {@link Db} works. */
    static <T extends Settings> T get(Class<T> type) {
        return Engine.get().settingsGet(type);
    }
}
