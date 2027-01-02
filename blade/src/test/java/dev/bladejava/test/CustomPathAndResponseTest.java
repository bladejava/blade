package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Prefix;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomPathAndResponseTest {

    public record Item(long id, String title) {}

    public static class ItemsApp {
        @Read(value = EVERYONE, path = "/feed.xml", about = "RSS feed")
        public Response feed() {
            return Response.of("application/rss+xml; charset=utf-8", "<rss><channel><title>Blade</title></channel></rss>")
                    .header("X-Feed", "v1");
        }

        @Read(value = EVERYONE, path = "/blob/{name}")
        public Response blob(String name) {
            return Response.of("application/octet-stream", name.getBytes(StandardCharsets.UTF_8))
                    .status(201)
                    .header("X-Blob-Name", name);
        }

        @Read(value = EVERYONE, path = "/go")
        public Response go() {
            return Response.redirect("https://example.com/landing").status(301);
        }

        @Read(value = EVERYONE, path = "/v1/items/featured")
        public Item featured() {
            return new Item(0, "Featured");
        }

        @Read(value = EVERYONE, path = "/v1/items/{id}")
        public Item getItem(long id, Optional<String> prefix) {
            return new Item(id, prefix.orElse("") + "item-" + id);
        }

        @Write(value = ANY_USER, path = "PUT /v1/items/{id}")
        public Item updateItem(long id, String title) {
            Db.run("insert into item(id, title) values(?, ?) on conflict (id) do update set title = excluded.title", id, title);
            return new Item(id, title);
        }

        @Write(value = ANY_USER, path = "PATCH /v1/items/{id}")
        public Item patchItem(long id, Optional<String> title) {
            var next = title.orElse("patched");
            Db.run("update item set title = ? where id = ?", next, id);
            return new Item(id, next);
        }

        @Write(value = ANY_USER, path = "DELETE /v1/items/{id}")
        public void deleteItem(long id) {
            Db.run("delete from item where id = ?", id);
        }

        @Write(value = ANY_USER, path = "POST /v1/receipts")
        public Response issueReceipt(String title) {
            Db.run("insert into hook_log(body) values(?)", title);
            return Response.of("text/plain", "receipt:" + title).status(201).header("X-Receipt", "1");
        }

        @Write(value = ANY_USER, path = "GET /v1/confirm/{token}")
        public String confirm(UUID token) {
            return "confirmed:" + token;
        }

        @Write(value = EVERYONE, path = "/hooks/custom")
        public void customWebhook(Request request) {
            if (!request.header("X-Hook").equals("ok")) throw new Problem("bad hook");
            Db.run("insert into hook_log(body) values(?)", request.body());
        }

        @Read(value = EVERYONE, path = "/hooks/count")
        public int hookCount() {
            return Db.one(int.class, "select count(*)::int from hook_log");
        }
    }

    @Prefix("/v2/orders")
    static class Orders {
        @Read(value = EVERYONE, path = "/")
        String all() { return "all"; }

        @Read(EVERYONE)
        String open() { return "open"; }

        @Read(value = EVERYONE, path = "/{id}")
        long find(long id) { return id; }

        @Write(value = EVERYONE, path = "DELETE /{id}")
        String cancel(long id) { return "cancelled " + id; }
    }

    @Test
    void aPrefixMovesTheActionsOfAClass() throws Exception {
        try (var blade = Server.start(new Orders())) {
            assertEquals("\"all\"", TestSupport.get(blade.port(), "/v2/orders").body());
            assertEquals("\"open\"", TestSupport.get(blade.port(), "/v2/orders/open").body());
            assertEquals("7", TestSupport.get(blade.port(), "/v2/orders/7").body());
            assertEquals("\"cancelled 7\"", TestSupport.request(blade.port(), "DELETE", "/v2/orders/7", Map.of("Sec-Fetch-Site", "same-origin"), null).body());
            assertEquals(404, TestSupport.get(blade.port(), "/api/orders/open").status);
        }
    }

    @Test
    void plusIsLiteralInPathsAndMeansSpaceInQueries() throws Exception {
        try (var app = Server.start(new Object() {
            @Read(value = EVERYONE, path = "/c++/{topic}")
            List<String> search(String topic, String q) {
                return List.of(topic, q);
            }
        })) {
            int port = app.port();
            assertEquals(List.of("a+b", "x y"), TestSupport.get(port, "/c%2B%2B/a+b?q=x+y").jsonArray());
            assertEquals(List.of("a+b", "x+y"), TestSupport.get(port, "/c++/a%2Bb?q=x%2By").jsonArray());
            assertEquals(List.of("a b/c%2B", "x"), TestSupport.get(port, "/c++/a%20b%2Fc%252B?q=x").jsonArray());
        }
    }

    @Test
    void responseFactoryMethodsSetStatusContentTypeAndRejectHeaderInjection() {
        var text = Response.of("text/plain", "hello");
        var bytes = Response.of("application/octet-stream", new byte[] {1, 2, 3}).status(201).header("X-Test", "ok");
        var redirect = Response.redirect("/next").status(307);
        assertNotNull(text);
        assertNotNull(bytes);
        assertNotNull(redirect);

        assertThrows(IllegalArgumentException.class, () -> Response.of("text/plain", "hi").status(99));
        assertThrows(IllegalArgumentException.class, () -> Response.of("text/plain", "hi").status(600));
        assertThrows(IllegalArgumentException.class, () -> Response.of("text/plain\r\nX-Bad: 1", "hi"));
        assertThrows(IllegalArgumentException.class, () -> Response.redirect("/ok\r\nSet-Cookie: evil=1"));
        assertThrows(IllegalArgumentException.class, () -> Response.of("text/plain", "hi").header("X-Good", "ok\nInjected: 1"));
        assertThrows(IllegalArgumentException.class, () -> Response.of("text/plain", "hi").header("X-Good", "ok\rInjected: 1"));
        assertThrows(IllegalArgumentException.class, () -> Response.of("text/plain", "hi").header("Bad:Name", "ok"));
        assertThrows(IllegalArgumentException.class, () -> Response.of("text/plain", "hi").header("X-Empty\0", "ok"));
    }

    @Test
    void reservedPrefixesAndInvalidCustomPathsStopStartup() {
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/blade") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/blade/sub") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/mcp") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/mcp/v1") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/health") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/health/db") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/api/blade") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/api/blade/me") String a() { return "x"; } });
        refused("reserved path", new Object() { @Read(value = EVERYONE, path = "/openapi.json") String a() { return "x"; } });

        refused("is a @Read, so its path cannot use POST", new Object() { @Read(value = EVERYONE, path = "POST /x") String a() { return "x"; } });
        refused("unsupported HTTP method", new Object() { @Write(value = EVERYONE, path = "TRACE /x") void a() {} });
        refused("has no parameter named 'missing'", new Object() { @Read(value = EVERYONE, path = "/items/{missing}") String a() { return "x"; } });
        refused("non-scalar type", new Object() { @Read(value = EVERYONE, path = "/items/{ids}") String a(List<String> ids) { return "x"; } });
        refused("non-scalar type", new Object() { @Read(value = EVERYONE, path = "/items/{id}") String a(Optional<Long> id) { return "x"; } });
        refused("non-scalar type", new Object() { @Write(value = EVERYONE, path = "/items/{item}") void a(Item item) {} });
        refused("cannot be a Response", new Object() { @Write(value = EVERYONE, path = "/job") Response a(Job job) { return Response.of("text/plain", "x"); } });
        refused("does not fit in a URL", new Object() { @Write(value = EVERYONE, path = "GET /items") void a(Item item) {} });
    }

    @Test
    void conflictingRoutesStopStartupWhileDifferentMethodsOnSamePathCoexist() {
        refused("same route", new Object() {
            @Read(value = EVERYONE, path = "/v1/items/{id}") String one(long id) { return "1"; }
            @Read(value = EVERYONE, path = "/v1/items/{slug}") String two(String slug) { return "2"; }
        });
        refused("same route", new Object() {
            @Read(EVERYONE) String ping() { return "1"; }
            @Read(value = EVERYONE, path = "/api/customPathAndResponseTest/ping") String pong() { return "2"; }
        });
        refused("same route", new Object() {
            @Write(value = EVERYONE, path = "PUT /v1/items/{id}") void a(long id) {}
            @Write(value = EVERYONE, path = "PUT /v1/items/{other}") void b(long other) {}
        });
    }

    @Test
    void customPathsExtractParametersDispatchHttpMethodsAndReturnRawResponses() throws Exception {
        try (var app = Server.make(
                "create table item(id bigint primary key, title text not null)",
                "create table hook_log(body text not null)").startAndDrop(new ItemsApp())) {
            int port = app.port();

            // Raw XML Response
            var feed = TestSupport.get(port, "/feed.xml");
            assertEquals(200, feed.status);
            assertEquals("application/rss+xml; charset=utf-8", feed.header("content-type"));
            assertEquals("v1", feed.header("x-feed"));
            assertEquals("<rss><channel><title>Blade</title></channel></rss>", feed.body());
            TestSupport.assertFramingHeaders(feed);
            assertNotNull(feed.header("x-blade-version"));
            assertNotNull(feed.header("request-id"));

            // Raw byte[] Response with custom status and path param
            var blob = TestSupport.get(port, "/blob/hello%20world");
            assertEquals(201, blob.status);
            assertEquals("hello world", blob.header("x-blob-name"));
            assertArrayEquals("hello world".getBytes(StandardCharsets.UTF_8), blob.bodyBytes);

            // Redirect Response
            var go = TestSupport.get(port, "/go");
            assertEquals(301, go.status);
            assertEquals("https://example.com/landing", go.header("location"));

            // Literal route wins over parameterized route
            var featured = TestSupport.get(port, "/v1/items/featured");
            assertEquals(200, featured.status);
            assertEquals("Featured", featured.jsonObject().get("title"));

            // Parameterized GET with extra query param and invalid path param -> 400 with field
            var item = TestSupport.get(port, "/v1/items/42?prefix=top-");
            assertEquals(200, item.status, item.body());
            assertEquals(42L, TestSupport.Json.asLong(item.jsonObject().get("id")));
            assertEquals("top-item-42", item.jsonObject().get("title"));

            var badId = TestSupport.get(port, "/v1/items/notANumber");
            TestSupport.assertErrorJson(badId, 400, "id");
            assertEquals("id", badId.jsonObject().get("field"));

            // PUT, PATCH, DELETE on /v1/items/{id}
            var put = TestSupport.request(port, "PUT", "/v1/items/7",
                    Map.of("Content-Type", "application/json"), "{\"title\":\"First\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, put.status, put.body());
            assertEquals("First", put.jsonObject().get("title"));

            var patch = TestSupport.request(port, "PATCH", "/v1/items/7",
                    Map.of("Content-Type", "application/json"), "{\"title\":\"Second\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, patch.status, patch.body());
            assertEquals("Second", patch.jsonObject().get("title"));

            // Empty DELETE without Content-Type works
            var del = TestSupport.request(port, "DELETE", "/v1/items/7", Map.of(), null);
            assertEquals(204, del.status, del.body());

            // Wrong method returns 405 with Allow
            var wrongMethod = TestSupport.postJson(port, "/v1/items/7", "{}");
            assertEquals(405, wrongMethod.status);
            assertTrue(wrongMethod.header("allow").contains("GET"));
            assertTrue(wrongMethod.header("allow").contains("DELETE"));

            // Custom webhook path skips Origin check
            var hook = TestSupport.rawExchange(port, "POST /hooks/custom HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nOrigin: https://stripe.example\r\nContent-Type: text/plain\r\nX-Hook: ok\r\nContent-Length: 4\r\nConnection: close\r\n\r\nping");
            assertEquals(204, hook.status, hook.body());
            assertEquals("1", TestSupport.get(port, "/hooks/count").body());

            // Idempotent write returning Response replays status, headers, and body without re-running
            var r1 = TestSupport.request(port, "POST", "/v1/receipts",
                    Map.of("Content-Type", "application/json", "Idempotency-Key", "rec-1"),
                    "{\"title\":\"hat\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(201, r1.status);
            assertEquals("1", r1.header("x-receipt"));
            assertEquals("receipt:hat", r1.body());

            var r2 = TestSupport.request(port, "POST", "/v1/receipts",
                    Map.of("Content-Type", "application/json", "Idempotency-Key", "rec-1"),
                    "{\"title\":\"hat\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(201, r2.status);
            assertEquals("1", r2.header("x-receipt"));
            assertEquals("receipt:hat", r2.body());
            assertEquals("2", TestSupport.get(port, "/hooks/count").body());
        }
    }

    @Test
    void getWriteWithCookieRequiresTopLevelNavigateMode() throws Exception {
        try (var app = Server.make(
                "create table item(id bigint primary key, title text not null)",
                "create table hook_log(body text not null)").startAndDrop(new ItemsApp())) {
            int port = app.port();
            var token = app.signIn("Alice");
            var uuid = UUID.randomUUID();

            // Bearer token works without Sec-Fetch-Mode
            var bearerOk = TestSupport.rawExchange(port, "GET /v1/confirm/" + uuid + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nAuthorization: Bearer " + token + "\r\nConnection: close\r\n\r\n");
            assertEquals(200, bearerOk.status, bearerOk.body());

            // Cookie without Sec-Fetch-Mode -> 403
            var cookieNoMode = TestSupport.rawExchange(port, "GET /v1/confirm/" + uuid + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nCookie: blade=" + token + "\r\nConnection: close\r\n\r\n");
            assertEquals(403, cookieNoMode.status, cookieNoMode.body());

            // Cookie with Sec-Fetch-Mode: no-cors -> 403
            var cookieCors = TestSupport.rawExchange(port, "GET /v1/confirm/" + uuid + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nCookie: blade=" + token + "\r\nSec-Fetch-Mode: cors\r\nConnection: close\r\n\r\n");
            assertEquals(403, cookieCors.status, cookieCors.body());

            // Cookie with Sec-Fetch-Mode: navigate -> 200
            var cookieNavigate = TestSupport.rawExchange(port, "GET /v1/confirm/" + uuid + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nCookie: blade=" + token + "\r\nSec-Fetch-Mode: navigate\r\nConnection: close\r\n\r\n");
            assertEquals(200, cookieNavigate.status, cookieNavigate.body());
            assertEquals("\"confirmed:" + uuid + "\"", cookieNavigate.body());
        }
    }

    @Test
    void strangerReplayCatchesUserReadReturningResponse() throws Exception {
        var app = Server.start(new Object() {
            @Read(path = "/secret/{id}")
            Response secret(User me, long id) {
                if (me.id() < 0) return Response.of("text/plain", "");
                return Response.of("text/plain", "shared-" + id);
            }
        });
        var ann = app.signIn("Ann");
        var res = TestSupport.rawExchange(app.port(), "GET /secret/1 HTTP/1.1\r\nHost: 127.0.0.1:" + app.port()
                + "\r\nAuthorization: Bearer " + ann + "\r\nConnection: close\r\n\r\n");
        assertEquals(500, res.status);
        var closeEx = assertThrows(RuntimeException.class, app::close);
        assertTrue(closeEx.getMessage().contains("secret"), closeEx.getMessage());
    }

    private static void refused(String expected, Object program) {
        var e = assertThrows(IllegalStateException.class, () -> Server.start(program).close());
        assertTrue(e.getMessage().contains(expected), "Expected '" + expected + "' in: " + e.getMessage());
    }
}
