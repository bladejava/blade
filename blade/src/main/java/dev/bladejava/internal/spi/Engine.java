package dev.bladejava.internal.spi;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.ServiceLoader;
import java.util.UUID;

/**
 * The single boundary from the public types in {@code dev.bladejava} into the engine implementation.
 * Signatures use only JDK types so {@code spi} has no dependency on any other Blade package.
 */
public interface Engine {
    int DEFAULT_PORT = 9000;

    static Engine get() {
        return Holder.INSTANCE;
    }

    /** A running Blade server behind {@code dev.bladejava.Blade}. */
    interface Handle extends AutoCloseable {
        String signIn(String name);

        Object userForToken(String token);

        Object callAction(Object user, Serializable reference, Object[] arguments);

        void answer(boolean yes);

        void advance(Duration time);

        int port();

        @Override
        void close();
    }

    void main(String... arguments);

    Handle run(Object... instead);

    <T> List<T> dbList(Class<T> type, String sql, Object... values);

    <T> T dbOne(Class<T> type, String sql, Object... values);

    Object dbPage(Class<?> type, Object paging, String sql, Object... values);

    Object dbAfter(Class<?> type, Object paging, String sql, Object... values);

    int dbRun(String sql, Object... values);

    Instant dbNow();

    String jsonWrite(Object value);

    <T> T jsonRead(String text, Class<T> type);

    String jsonPrint(Object tree);

    void mailSend(String to, String subject, String text, Object... args);

    <T> T settingsGet(Class<T> type);

    void jobSay(String key, Object value);

    void jobShow(String text);

    void jobStart(String key, OptionalLong userId, Serializable method, List<Object> arguments);

    int maxFileBytes();

    String cleanFilename(String raw);

    String cleanContentType(String raw);

    byte[] loadUploadBytes(UUID id, Object fallbackDb);

    void markUploadPublic(UUID id);

    void deleteUpload(UUID id);

    final class Holder {
        static final Engine INSTANCE = ServiceLoader.load(Engine.class, Engine.class.getClassLoader())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No Blade engine implementation found via ServiceLoader."));

        private Holder() {}
    }
}
