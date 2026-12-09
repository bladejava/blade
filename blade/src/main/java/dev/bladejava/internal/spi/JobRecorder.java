package dev.bladejava.internal.spi;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Decides what each {@code Job} step does: really run it, or compare it with the recorded journal. */
public interface JobRecorder {
    enum Kind { SAVE, RETRY, ONCE }

    Object call(Kind kind, Serializable method, List<Object> arguments);

    boolean ask(OptionalLong user, Optional<String> role, String question, Optional<Duration> limit);

    <T> Optional<T> hear(Class<T> type, Optional<String> key, Duration limit);

    void sleep(Duration duration);

    Instant now();

    String key();

    <T> T think(Class<T> type, Optional<String> model, String question, List<String> tools);
}
