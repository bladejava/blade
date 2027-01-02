package dev.bladejava.test;

import dev.bladejava.Job;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebAndOpenApiTest {

    public record Item(long id, String title) {}

    public record Node(String name, Optional<Node> next) {}

    public static class WebApp {
        @Read(value = EVERYONE, about = "List items")
        public List<Item> items() {
            return List.of(new Item(1, "One"));
        }

        @Read(value = EVERYONE, path = "/v1/items/{id}", about = "Get one item")
        public Item getItem(long id, Optional<Boolean> verbose) {
            return new Item(id, verbose.orElse(false) ? "Verbose" : "Short");
        }

        @Write(value = ANY_USER, path = "DELETE /v1/items/{id}", about = "Delete item")
        public void removeItem(User me, long id) {}

        @Write(value = ADMIN, about = "Run background work")
        public String longWork(Job job, Node node) {
            return node.name();
        }
    }

    @Test
    void everyResponseCarriesBladeVersionAndRequestIdHeaders() throws Exception {
        try (var app = Server.start(new WebApp())) {
            int port = app.port();
            var r1 = TestSupport.get(port, "/api/webApp/items");
            var r2 = TestSupport.get(port, "/api/missing");
            var r3 = TestSupport.postJson(port, "/api/webApp/items", "{}");
            var r4 = TestSupport.request(port, "GET", "/api/webApp/items", Map.of("Origin", "http://evil.com"), null);

            var v1 = r1.header("x-blade-version");
            assertNotNull(v1);
            assertFalse(v1.isBlank());
            assertEquals(v1, r2.header("x-blade-version"));
            assertEquals(v1, r3.header("x-blade-version"));
            assertEquals(v1, r4.header("x-blade-version"));

            var id1 = r1.header("request-id");
            var id2 = r2.header("request-id");
            assertNotNull(id1);
            assertNotNull(id2);
            assertNotEquals(id1, id2);
            assertNotNull(r3.header("request-id"));
            assertNotNull(r4.header("request-id"));
        }
    }

    @Test
    void bladeMeReturnsNullWhenUnauthenticatedAndUserDetailsWhenSignedIn() throws Exception {
        try (var app = Server.start(new WebApp())) {
            int port = app.port();
            var anon = new Client(port, "");
            var bob = Client.of(app, "Bob");
            var admin = new Client(port, Server.admin(port).orElseThrow());

            var rAnon = anon.get("/api/blade/me");
            assertEquals(200, rAnon.status());
            assertEquals("{\"user\":null}", rAnon.body());

            var rBob = bob.get("/api/blade/me");
            assertEquals(200, rBob.status());
            var bobUser = TestSupport.Json.asObject(TestSupport.Json.asObject(TestSupport.Json.parse(rBob.body())).get("user"));
            assertEquals("Bob", bobUser.get("name"));
            assertEquals("bob@example.com", bobUser.get("email"));
            assertEquals(false, bobUser.get("admin"));

            var rAdmin = admin.get("/api/blade/me");
            assertEquals(200, rAdmin.status());
            var adminUser = TestSupport.Json.asObject(TestSupport.Json.asObject(TestSupport.Json.parse(rAdmin.body())).get("user"));
            assertEquals(true, adminUser.get("admin"));

            assertEquals(405, anon.post("/api/blade/me", "{}").status());
        }
    }

    @Test
    void bladeErrorsPersistsFrontendErrorsWithSizeAndSchemaLimits() throws Exception {
        var server = Server.make();
        try (var app = server.startAndDrop(new WebApp())) {
            int port = app.port();

            var ok = TestSupport.postJson(port, "/api/blade/errors",
                    "{\"message\":\"TypeError: x\",\"stack\":\"at App.tsx:10\",\"info\":\"render\",\"url\":\"/app\"}");
            assertEquals(204, ok.status, ok.body());

            try (var conn = DriverManager.getConnection(server.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select message, stack, info, url from blade_error")) {
                assertTrue(rs.next());
                assertEquals("TypeError: x", rs.getString("message"));
                assertEquals("at App.tsx:10", rs.getString("stack"));
                assertEquals("render", rs.getString("info"));
                assertEquals("/app", rs.getString("url"));
            }

            // Oversized error payload (> 16 KB) -> 413
            var huge = "{\"message\":\"" + "x".repeat(20_000) + "\"}";
            assertEquals(413, TestSupport.postJson(port, "/api/blade/errors", huge).status);

            // Unknown field -> 400
            assertEquals(400, TestSupport.postJson(port, "/api/blade/errors", "{\"message\":\"x\",\"extra\":1}").status);

            // Wrong Content-Type -> 415
            assertEquals(415, TestSupport.request(port, "POST", "/api/blade/errors",
                    Map.of("Content-Type", "text/plain"), "oops".getBytes(StandardCharsets.UTF_8)).status);
        }
    }

    @Test
    void openApiDescribesAllActionsAndRestrictsOnlineAccessToAdmins() throws Exception {
        // Local dev mode: unauthenticated GET /openapi.json succeeds
        try (var local = Server.start(new WebApp())) {
            var res = new Client(local.port(), "").get("/openapi.json");
            assertEquals(200, res.status());
            var doc = TestSupport.Json.asObject(TestSupport.Json.parse(res.body()));
            assertEquals("3.1.0", doc.get("openapi"));
            var paths = TestSupport.Json.asObject(doc.get("paths"));
            assertTrue(paths.containsKey("/api/webApp/items"));
            assertTrue(paths.containsKey("/v1/items/{id}"));
            assertTrue(paths.containsKey("/api/webApp/longWork"));
            // Built-in blade group actions must also be present in OpenAPI
            for (var builtIn : List.of("/api/blade/changeName", "/api/blade/changePassword", "/api/blade/deleteAccount",
                    "/api/blade/setup2fa", "/api/blade/enable2fa", "/api/blade/disable2fa",
                    "/api/blade/tokens", "/api/blade/createToken", "/api/blade/deleteToken")) {
                assertTrue(paths.containsKey(builtIn), "OpenAPI missing built-in action " + builtIn);
            }

            var itemPath = TestSupport.Json.asObject(paths.get("/v1/items/{id}"));
            assertTrue(itemPath.containsKey("get"));
            assertTrue(itemPath.containsKey("delete"));

            var components = TestSupport.Json.asObject(doc.get("components"));
            var schemas = TestSupport.Json.asObject(components.get("schemas"));
            assertTrue(schemas.containsKey("Item"));
            assertTrue(schemas.containsKey("Node"));
            assertTrue(schemas.containsKey("BladeJobRef"));
            assertTrue(components.containsKey("securitySchemes"));
        }

        // Online mode: non-admin receives 403, unauthenticated 401, admin API token 403, admin session 200
        try (var online = Server.make().online().startAndDrop(new WebApp())) {
            int port = online.port();
            var anon = new Client(port, "");
            var bob = Client.of(online, "Bob");
            var adminToken = Server.admin(port).orElseThrow();
            var admin = new Client(port, adminToken);

            // Admin creates a Personal API Token -> must NOT be allowed to bypass /openapi.json restriction
            var created = TestSupport.request(port, "POST", "/api/blade/createToken",
                    Map.of("Authorization", "Bearer " + adminToken, "Content-Type", "application/json"),
                    "{\"name\":\"ci\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, created.status, created.body());
            var adminApiToken = new Client(port, TestSupport.Json.asString(created.jsonObject().get("token")));

            assertEquals(401, anon.get("/openapi.json").status());
            assertEquals(403, bob.get("/openapi.json").status());
            assertEquals(403, adminApiToken.get("/openapi.json").status(), "Admin API token must not access /openapi.json");
            assertEquals(200, admin.get("/openapi.json").status());
        }
    }

    @Test
    void staticFilesServeCleanUrlsSpaFallbackAndPreventPathTraversal(@TempDir Path tempDir) throws Exception {
        var dist = tempDir.resolve("dist");
        Files.createDirectories(dist.resolve("assets"));
        Files.createDirectories(dist.resolve("pricing"));
        Files.writeString(dist.resolve("index.html"), "<html>root</html>", StandardCharsets.UTF_8);
        Files.writeString(dist.resolve("_fallback.html"), "<html>fallback</html>", StandardCharsets.UTF_8);
        Files.writeString(dist.resolve("about.html"), "<html>about</html>", StandardCharsets.UTF_8);
        Files.writeString(dist.resolve("pricing/index.html"), "<html>pricing</html>", StandardCharsets.UTF_8);
        Files.writeString(dist.resolve("assets/app-123.js"), "console.log(1);", StandardCharsets.UTF_8);
        Files.writeString(dist.resolve("assets/a+b.txt"), "plus");
        Files.writeString(dist.resolve("assets/a b.txt"), "space");
        Files.writeString(tempDir.resolve("secret.txt"), "TOP_SECRET", StandardCharsets.UTF_8);

        System.setProperty("blade.web", dist.toString());
        try (var app = Server.start(new WebApp())) {
            int port = app.port();

            var root = TestSupport.get(port, "/");
            assertEquals(200, root.status);
            assertEquals("<html>root</html>", root.body());
            assertTrue(root.header("content-type").startsWith("text/html"));
            TestSupport.assertFramingHeaders(root);
            assertNotNull(root.header("x-blade-version"));
            assertNotNull(root.header("request-id"));

            var about = TestSupport.get(port, "/about");
            assertEquals(200, about.status);
            assertEquals("<html>about</html>", about.body());

            var pricing = TestSupport.get(port, "/pricing");
            assertEquals(200, pricing.status);
            assertEquals("<html>pricing</html>", pricing.body());

            var spa = TestSupport.get(port, "/workspace/item/99");
            assertEquals(200, spa.status);
            assertEquals("<html>fallback</html>", spa.body());

            var js = TestSupport.get(port, "/assets/app-123.js");
            assertEquals(200, js.status);
            assertEquals("text/javascript; charset=utf-8", js.header("content-type"));
            assertEquals("public, max-age=31536000, immutable", js.header("cache-control"));

            assertEquals("plus", TestSupport.get(port, "/assets/a+b.txt").body());
            assertEquals("plus", TestSupport.get(port, "/assets/a%2Bb.txt").body());
            assertEquals("space", TestSupport.get(port, "/assets/a%20b.txt").body());

            // Missing asset with file extension must be 404, not SPA fallback
            assertEquals(404, TestSupport.get(port, "/assets/missing.js").status);

            // Path traversal blocked
            assertEquals(404, TestSupport.get(port, "/../secret.txt").status);
            assertEquals(404, TestSupport.get(port, "/%2e%2e/secret.txt").status);

            // API, /blade, /openapi.json, custom path are never intercepted by static fallback
            assertEquals(404, TestSupport.get(port, "/api/noSuchAction").status);
            assertEquals(403, TestSupport.get(port, "/blade").status); // /blade rejects Bearer tokens, never falls back to SPA index.html
            assertEquals(200, TestSupport.get(port, "/openapi.json").status);
            assertEquals(200, TestSupport.get(port, "/v1/items/5").status);
        } finally {
            System.clearProperty("blade.web");
        }
    }

    @Test
    void corsPreflightAndCrossOriginRequestsRespectBladeCorsOrigins() throws Exception {
        // 1. Default (unconfigured): strict same-origin policy rejects cross-origin OPTIONS and GET with no ACAO header
        try (var strict = Server.start(new WebApp())) {
            int port = strict.port();
            var preflight = TestSupport.request(port, "OPTIONS", "/api/webApp/items",
                    Map.of("Origin", "https://app.example.com", "Access-Control-Request-Method", "POST"), null);
            assertEquals(403, preflight.status, preflight.body());
            assertEquals(null, preflight.header("access-control-allow-origin"));

            var cross = TestSupport.request(port, "GET", "/api/webApp/items",
                    Map.of("Origin", "https://app.example.com"), null);
            assertEquals(403, cross.status, cross.body());
            assertEquals(null, cross.header("access-control-allow-origin"));
        }

        // 2. Configured via BLADE_CORS_ORIGINS env var
        try (var cors = Server.make()
                .env(Map.of("BLADE_CORS_ORIGINS", "https://app.example.com, https://admin.example.com/"))
                .startAndDrop(new WebApp())) {
            int port = cors.port();

            // Allowed origin preflight -> 204 with ACAO, ACAH (Authorization, Content-Type, Idempotency-Key), ACAM
            var preflight = TestSupport.rawExchange(port,
                    "OPTIONS /v1/items/1 HTTP/1.1\r\nHost: 127.0.0.1:" + port
                            + "\r\nOrigin: https://app.example.com"
                            + "\r\nAccess-Control-Request-Method: DELETE"
                            + "\r\nAccess-Control-Request-Headers: Authorization, Content-Type, Idempotency-Key"
                            + "\r\nConnection: close\r\n\r\n");
            assertEquals(204, preflight.status, preflight.body());
            assertEquals("https://app.example.com", preflight.header("access-control-allow-origin"));
            assertTrue(String.valueOf(preflight.header("access-control-allow-headers")).contains("Authorization"), String.valueOf(preflight.header("access-control-allow-headers")));
            assertTrue(String.valueOf(preflight.header("access-control-allow-headers")).contains("Content-Type"), String.valueOf(preflight.header("access-control-allow-headers")));
            assertTrue(String.valueOf(preflight.header("access-control-allow-headers")).contains("Idempotency-Key"), String.valueOf(preflight.header("access-control-allow-headers")));
            assertTrue(String.valueOf(preflight.header("access-control-allow-methods")).contains("GET"), String.valueOf(preflight.header("access-control-allow-methods")));
            assertTrue(String.valueOf(preflight.header("access-control-allow-methods")).contains("POST"), String.valueOf(preflight.header("access-control-allow-methods")));
            assertTrue(String.valueOf(preflight.header("access-control-allow-methods")).contains("DELETE"), String.valueOf(preflight.header("access-control-allow-methods")));
            assertTrue(String.valueOf(preflight.header("access-control-allow-methods")).contains("OPTIONS"), String.valueOf(preflight.header("access-control-allow-methods")));
            assertEquals("Origin", preflight.header("vary"));

            // Second allowed origin (trailing slash normalized) works for actual GET and DELETE
            var getRes = TestSupport.request(port, "GET", "/api/webApp/items",
                    Map.of("Origin", "https://admin.example.com"), null);
            assertEquals(200, getRes.status, getRes.body());
            assertEquals("https://admin.example.com", getRes.header("access-control-allow-origin"));
            assertEquals("Origin", getRes.header("vary"));

            var bob = cors.signIn("Bob");
            var delRes = TestSupport.request(port, "DELETE", "/v1/items/1",
                    Map.of("Origin", "https://app.example.com", "Authorization", "Bearer " + bob), null);
            assertEquals(204, delRes.status, delRes.body());
            assertEquals("https://app.example.com", delRes.header("access-control-allow-origin"));

            // Unlisted origin is still rejected with 403 and no ACAO header
            var evilOpt = TestSupport.request(port, "OPTIONS", "/api/webApp/items",
                    Map.of("Origin", "https://evil.example"), null);
            assertEquals(403, evilOpt.status);
            assertEquals(null, evilOpt.header("access-control-allow-origin"));

            var evilGet = TestSupport.request(port, "GET", "/api/webApp/items",
                    Map.of("Origin", "https://evil.example"), null);
            assertEquals(403, evilGet.status);
            assertEquals(null, evilGet.header("access-control-allow-origin"));
        }

        // 3. Configured dynamically via /blade settings (corsOrigins) without restart
        try (var dynamic = Server.make().withoutAutoAdmin().startAndDrop(new WebApp())) {
            int port = dynamic.port();
            var signupBody = "{\"name\":\"Admin\",\"email\":\"cors@ex.test\",\"password\":\"cors-admin-pass-123\"}";
            var signup = TestSupport.rawExchange(port,
                    "POST /api/blade/signup HTTP/1.1\r\nHost: 127.0.0.1:" + port
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + signupBody.length() + "\r\nConnection: close\r\n\r\n"
                            + signupBody);
            assertEquals(200, signup.status, signup.body());
            var cookie = signup.header("set-cookie").split(";", 2)[0];

            assertEquals(403, TestSupport.request(port, "GET", "/api/webApp/items",
                    Map.of("Origin", "https://spa.example.com"), null).status);

            var saveBody = "{\"version\":0,\"values\":{\"corsOrigins\":\"https://spa.example.com\"}}";
            var saved = TestSupport.rawExchange(port,
                    "POST /api/blade/settings/blade HTTP/1.1\r\nHost: 127.0.0.1:" + port
                            + "\r\nCookie: " + cookie + "\r\nSec-Fetch-Site: same-origin"
                            + "\r\nContent-Type: application/json\r\nContent-Length: " + saveBody.length()
                            + "\r\nConnection: close\r\n\r\n" + saveBody);
            assertEquals(200, saved.status, saved.body());

            var after = TestSupport.request(port, "GET", "/api/webApp/items",
                    Map.of("Origin", "https://spa.example.com"), null);
            assertEquals(200, after.status, after.body());
            assertEquals("https://spa.example.com", after.header("access-control-allow-origin"));
        }
    }
}
