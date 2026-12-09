package dev.bladejava.internal.model;

import dev.bladejava.Upload;
import dev.bladejava.User;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * File-storage hook used by {@link Types} and {@link Action} without depending on {@code internal.run.FilesStore}.
 */
public interface Uploads {
    ScopedValue<Uploads> STORE = ScopedValue.newInstance();
    ScopedValue<Optional<User>> CALLER = ScopedValue.newInstance();
    ScopedValue<Boolean> SIGN_OUTPUT = ScopedValue.newInstance();

    static Uploads active() {
        return STORE.isBound() ? STORE.get() : null;
    }

    Upload resolveForCaller(UUID id, Optional<User> caller);

    Upload loadMetadata(UUID id);

    UUID ensureStored(Upload upload, Optional<User> owner);

    Map<String, Object> toSignedJson(Upload upload);
}
