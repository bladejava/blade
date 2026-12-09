package dev.bladejava;

import dev.bladejava.internal.spi.Access;
import dev.bladejava.internal.spi.Engine;
import dev.bladejava.internal.spi.JobRecorder;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Package-private bridge installed into {@link Access} so engine internals can reach package-private members
 * of public types in {@code dev.bladejava} without making them public.
 */
final class Internal {
    static {
        Access.install(new Access() {
            @Override
            public Object wrapBlade(Engine.Handle handle) {
                return new Blade(handle);
            }

            @Override
            public Engine.Handle unwrapBlade(Object blade) {
                return ((Blade) blade).handle;
            }

            @Override
            public Object newJob(JobRecorder recorder) {
                return new Job(recorder);
            }

            @Override
            public Object newJson(Object tree) {
                return new Json(tree);
            }

            @Override
            public Object jsonTree(Object json) {
                return ((Json) json).tree();
            }

            @Override
            public Object newUser(long id, String name, String email, boolean admin, boolean guest, Set<String> roles) {
                return new User(id, name, email, admin, guest, roles);
            }

            @Override
            public boolean isGuest(Object user) {
                return ((User) user).isGuest();
            }

            @Override
            public Set<String> userRoles(Object user) {
                return ((User) user).roles();
            }

            @Override
            public RuntimeException newProblem(int status, String code, String message, Optional<String> field) {
                return new Problem(status, code, message, field);
            }

            @Override
            public int problemStatus(RuntimeException problem) {
                return ((Problem) problem).status;
            }

            @Override
            public String problemCode(RuntimeException problem) {
                return ((Problem) problem).code;
            }

            @Override
            public Optional<String> problemField(RuntimeException problem) {
                return ((Problem) problem).field;
            }

            @Override
            public Object newRequest(String body, UnaryOperator<String> headers, UnaryOperator<String> query, String ip) {
                return new Request(body, headers, query, ip);
            }

            @Override
            public Object newRequest(String body, Map<String, String> headers, Map<String, String> query, String ip) {
                return new Request(body, headers, query, ip);
            }

            @Override
            public Map<String, String> requestHeaders(Object request) {
                return ((Request) request).headerMap();
            }

            @Override
            public Map<String, String> requestQueries(Object request) {
                return ((Request) request).queryMap();
            }

            @Override
            public int responseStatus(Object response) {
                return ((Response) response).statusCode();
            }

            @Override
            public String responseContentType(Object response) {
                return ((Response) response).contentType();
            }

            @Override
            public byte[] responseBody(Object response) {
                return ((Response) response).bodyBytes();
            }

            @Override
            public Map<String, String> responseHeaders(Object response) {
                return ((Response) response).headersMap();
            }

            @Override
            public Object newUpload(UUID id, String name, String type, long size, boolean isPublic, byte[] bytes, Object database) {
                return new Upload(id, name, type, size, isPublic, bytes, database);
            }

            @Override
            public UUID uploadId(Object upload) {
                return ((Upload) upload).id();
            }

            @Override
            public boolean uploadIsPublic(Object upload) {
                return ((Upload) upload).isPublic();
            }

            @Override
            public void uploadMarkStored(Object upload, UUID storedId, Object database) {
                ((Upload) upload).markStored(storedId, database);
            }

            @Override
            public Object newPaging(int page, int size, Optional<String> after) {
                return new Paging(page, size, after);
            }

            @Override
            public int pagingPage(Object paging) {
                return ((Paging) paging).page;
            }

            @Override
            public int pagingSize(Object paging) {
                return ((Paging) paging).size;
            }

            @Override
            public Optional<String> pagingAfter(Object paging) {
                return ((Paging) paging).after;
            }

            @Override
            public Optional<ModelTurn> nextModelTurn(Object model) {
                return ((Model) model).nextTurn().map(t -> new ModelTurn(t.text(), t.action(), t.arguments()));
            }

            @Override
            public int modelUsedTurns(Object model) {
                return ((Model) model).usedTurns();
            }

            @Override
            public int modelTurnCount(Object model) {
                return ((Model) model).turns.size();
            }
        });
    }

    private Internal() {}
}
