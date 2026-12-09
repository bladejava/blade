package dev.bladejava.internal.spi;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Bridge for engine internals to construct and inspect package-private members of {@code dev.bladejava} public types
 * without widening the public API surface. Installed once by {@code dev.bladejava.Internal}.
 */
public interface Access {

    static Access get() {
        var current = Holder.instance;
        if (current != null) return current;
        try {
            Class.forName("dev.bladejava.Internal", true, Access.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("dev.bladejava.Internal is missing", e);
        }
        if (Holder.instance == null) throw new IllegalStateException("dev.bladejava.Internal did not install Access");
        return Holder.instance;
    }

    static void install(Access access) {
        Holder.instance = access;
    }

    final class Holder {
        static volatile Access instance;

        private Holder() {}
    }

    // Blade
    Object wrapBlade(Engine.Handle handle);

    Engine.Handle unwrapBlade(Object blade);

    // Job
    Object newJob(JobRecorder recorder);

    // Json
    Object newJson(Object tree);

    Object jsonTree(Object json);

    // User
    Object newUser(long id, String name, String email, boolean admin, boolean guest, Set<String> roles);

    boolean isGuest(Object user);

    Set<String> userRoles(Object user);

    // Problem
    RuntimeException newProblem(int status, String code, String message, Optional<String> field);

    int problemStatus(RuntimeException problem);

    String problemCode(RuntimeException problem);

    Optional<String> problemField(RuntimeException problem);

    // Request
    Object newRequest(String body, UnaryOperator<String> headers, UnaryOperator<String> query, String ip);

    Object newRequest(String body, Map<String, String> headers, Map<String, String> query, String ip);

    Map<String, String> requestHeaders(Object request);

    Map<String, String> requestQueries(Object request);

    // Response
    int responseStatus(Object response);

    String responseContentType(Object response);

    byte[] responseBody(Object response);

    Map<String, String> responseHeaders(Object response);

    // Upload
    Object newUpload(UUID id, String name, String type, long size, boolean isPublic, byte[] bytes, Object database);

    UUID uploadId(Object upload);

    boolean uploadIsPublic(Object upload);

    void uploadMarkStored(Object upload, UUID storedId, Object database);

    // Paging
    Object newPaging(int page, int size, Optional<String> after);

    int pagingPage(Object paging);

    int pagingSize(Object paging);

    Optional<String> pagingAfter(Object paging);

    // Model
    record ModelTurn(Optional<String> text, Optional<String> action, List<Object> arguments) {}

    Optional<ModelTurn> nextModelTurn(Object model);

    int modelUsedTurns(Object model);

    int modelTurnCount(Object model);
}
