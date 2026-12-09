package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Page;
import dev.bladejava.Paging;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Slice;
import dev.bladejava.Write;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Db.page and Db.after: what they refuse at startup, and the pages a caller gets. */
class PagingTest {
    record Message(long id, String room, String text, Instant sentAt, Optional<String> note) {}

    record Text(String text) {}

    private static final String[] TABLES = {
            "create table message(id bigserial primary key, room text not null, text text not null, sent_at timestamptz not null default now(), note text)",
            "create table tag(message_id bigint not null references message, name text not null)"};

    static class Messages {
        @Write(EVERYONE)
        int add(String room, int count) {
            return Db.run("insert into message(room, text) select ?, 'm' || n from generate_series(1, ?::int) n", room, count);
        }

        @Write(EVERYONE)
        int tag(long message, String name) {
            return Db.run("insert into tag values(?, ?)", message, name);
        }

        @Read(EVERYONE)
        Page<Message> list(String room, Paging paging) {
            return Db.page(Message.class, paging, "select * from message where room = ? order by id desc", room);
        }

        @Read(EVERYONE)
        Slice<Message> history(String room, Paging paging) {
            return Db.after(Message.class, paging, "select * from message where room = ? order by id desc", room);
        }

        /** The join gives a message once for each tag, so its id is no longer unique. */
        @Read(EVERYONE)
        Slice<Message> tagged(Paging paging) {
            return Db.after(Message.class, paging, "select m.* from message m join tag t on t.message_id = m.id order by id");
        }
    }

    @Test
    void sqlThatCannotBePagedStopsStartup() {
        refused("A page needs an order by", new Object() {
            @Read(EVERYONE) Page<Message> a(Paging paging) { return Db.page(Message.class, paging, "select * from (select * from message order by id) q"); }
        });
        refused("Blade adds limit and offset itself", new Object() {
            @Read(EVERYONE) Page<Message> a(Paging paging) { return Db.page(Message.class, paging, "select * from message order by id limit 10"); }
        });
        refused("Blade adds limit and offset itself", new Object() {
            @Read(EVERYONE) Slice<Message> a(Paging paging) { return Db.after(Message.class, paging, "select * from message order by id offset 5"); }
        });
        refused("window function", new Object() {
            @Read(EVERYONE) Slice<Message> a(Paging paging) {
                return Db.after(Message.class, paging, "select m.* from (select *, row_number() over (partition by room) n from message) m order by id");
            }
        });
        refused("and not by 'lower(text)'", new Object() {
            @Read(EVERYONE) Slice<Message> a(Paging paging) { return Db.after(Message.class, paging, "select * from message order by lower(text), id"); }
        });
        refused("all asc or all desc", new Object() {
            @Read(EVERYONE) Slice<Message> a(Paging paging) { return Db.after(Message.class, paging, "select * from message order by sent_at desc, id"); }
        });
        refused("'id' is none of [text]", new Object() {
            @Read(EVERYONE) Slice<Text> a(Paging paging) { return Db.after(Text.class, paging, "select text from message order by id"); }
        });
        refused("the record needs the field id", new Object() {
            @Read(EVERYONE) Slice<Text> a(Paging paging) { return Db.after(Text.class, paging, "select text, id from message order by id"); }
        });
        refused("'note', which may be null", new Object() {
            @Read(EVERYONE) Slice<Message> a(Paging paging) { return Db.after(Message.class, paging, "select * from message order by note, id"); }
        });
        refused("'sent_at' last, which is not a column with a unique index", new Object() {
            @Read(EVERYONE) Slice<Message> a(Paging paging) { return Db.after(Message.class, paging, "select * from message order by sent_at desc"); }
        });
        // The SQL alone is fine; with Blade's limit after it, it is not.
        refused("Db.page reads a page with", new Object() {
            @Read(EVERYONE) Page<Message> a(Paging paging) { return Db.page(Message.class, paging, "select * from message order by id;"); }
        });
    }

    @Test
    void pagingFitsTheResult() {
        refusedAction("returns the Page of Db.page or the Slice of Db.after", new Object() {
            @Read(EVERYONE) List<Message> a(Paging paging) { return List.of(); }
        });
        refusedAction("Rename the parameter 'size'", new Object() {
            @Read(EVERYONE) Page<Message> a(int size, Paging paging) { return Db.page(Message.class, paging, "select * from message where id > ? order by id", size); }
        });
    }

    @Test
    void aCallerReadsPageAfterPage() throws Exception {
        try (var blade = Server.make(TABLES).startAndDrop(new Messages())) {
            var port = blade.port();
            TestSupport.postJson(port, "/api/messages/add", "{\"room\":\"a\",\"count\":7}");
            TestSupport.postJson(port, "/api/messages/add", "{\"room\":\"b\",\"count\":2}");

            var second = object(TestSupport.get(port, "/api/messages/list?room=a&page=2&size=3"));
            assertEquals(List.of(4L, 3L, 2L), ids(second));
            assertEquals(7L, TestSupport.Json.asLong(second.get("total")));
            assertEquals(2, TestSupport.Json.asInt(second.get("page")));
            assertEquals(3, TestSupport.Json.asInt(second.get("size")));
            var first = object(TestSupport.get(port, "/api/messages/list?room=a"));
            assertEquals(7, ids(first).size());
            assertEquals(20, TestSupport.Json.asInt(first.get("size")));

            var seen = new java.util.ArrayList<Long>();
            String next = null;
            do {
                var slice = object(TestSupport.get(port, "/api/messages/history?room=a&size=3" + (next == null ? "" : "&after=" + next)));
                seen.addAll(ids(slice));
                next = (String) slice.get("next");
            } while (next != null);
            assertEquals(List.of(7L, 6L, 5L, 4L, 3L, 2L, 1L), seen);

            var token = blade.signIn("Ann");
            var slice = blade.as(token).call(Messages::history, "a", Paging.page(1, 6));
            assertEquals(6, slice.items().size());
            var last = blade.as(token).call(Messages::history, "a", Paging.after(slice.next().orElseThrow(), 6));
            assertEquals(List.of(1L), last.items().stream().map(Message::id).toList());
            assertEquals(Optional.empty(), last.next());
            assertEquals(2, blade.as(token).call(Messages::list, "b", Paging.page(1, 5)).total());
        }
    }

    @Test
    void whatACallerSendsIsChecked() throws Exception {
        try (var blade = Server.make(TABLES).startAndDrop(new Messages())) {
            var port = blade.port();
            wrong(TestSupport.get(port, "/api/messages/list?room=a&size=101"), "size", "1 to 100");
            wrong(TestSupport.get(port, "/api/messages/list?room=a&page=0"), "page", "start at 1");
            wrong(TestSupport.get(port, "/api/messages/history?room=a&after=nonsense"), "after", "not a cursor");
            var text = Base64.getUrlEncoder().encodeToString("[\"seven\"]".getBytes(StandardCharsets.UTF_8));
            wrong(TestSupport.get(port, "/api/messages/history?room=a&after=" + text), "after", "");
            wrong(TestSupport.get(port, "/api/messages/list?room=a&after=x"), "after", "unknown");
        }
    }

    @Test
    void twoRowsThatTieWhereAPageEndsAreAnErrorAndNotALostRow() throws Exception {
        try (var blade = Server.make(TABLES).startAndDrop(new Messages())) {
            var port = blade.port();
            TestSupport.postJson(port, "/api/messages/add", "{\"room\":\"a\",\"count\":2}");
            TestSupport.postJson(port, "/api/messages/tag", "{\"message\":1,\"name\":\"x\"}");
            TestSupport.postJson(port, "/api/messages/tag", "{\"message\":1,\"name\":\"y\"}");
            TestSupport.postJson(port, "/api/messages/tag", "{\"message\":2,\"name\":\"x\"}");
            assertEquals(List.of(1L, 1L, 2L), ids(object(TestSupport.get(port, "/api/messages/tagged?size=3"))));
            var tie = TestSupport.get(port, "/api/messages/tagged?size=1");
            assertEquals(500, tie.status, tie.body());
        }
    }

    @Test
    void theApiDescribesPaging() throws Exception {
        try (var local = Server.make(TABLES).startAndDrop(new Messages())) {
            var doc = TestSupport.Json.asObject(TestSupport.Json.parse(new Client(local.port(), "").get("/openapi.json").body()));
            var paths = TestSupport.Json.asObject(doc.get("paths"));
            assertEquals(List.of("room", "page", "size"), parameters(paths, "/api/messages/list"));
            assertEquals(List.of("room", "after", "size"), parameters(paths, "/api/messages/history"));
            var history = TestSupport.Json.asObject(TestSupport.Json.asObject(paths.get("/api/messages/history")).get("get"));
            assertTrue(history.toString().contains("next"), history.toString());
        }
    }

    private static void wrong(TestSupport.RawResponse response, String field, String text) {
        TestSupport.assertErrorJson(response, 400, text);
        assertEquals(field, response.jsonObject().get("field"), response.body());
    }

    private static List<String> parameters(Map<String, Object> paths, String path) {
        var get = TestSupport.Json.asObject(TestSupport.Json.asObject(paths.get(path)).get("get"));
        return TestSupport.Json.asArray(get.get("parameters")).stream().map(one -> (String) TestSupport.Json.asObject(one).get("name")).toList();
    }

    private static Map<String, Object> object(TestSupport.RawResponse response) {
        assertEquals(200, response.status, response.body());
        return TestSupport.Json.asObject(TestSupport.Json.parse(response.body()));
    }

    private static List<Long> ids(Map<String, Object> page) {
        return TestSupport.Json.asArray(page.get("items")).stream().map(item -> TestSupport.Json.asLong(TestSupport.Json.asObject(item).get("id"))).toList();
    }

    private static void refused(String text, Object program) {
        var e = assertThrows(IllegalStateException.class, () -> Server.make(TABLES).startAndDrop(program).close());
        assertTrue(e.getMessage().contains(text), e.getMessage());
        assertTrue(e.getMessage().contains("PagingTest.java:"), e.getMessage());
    }

    private static void refusedAction(String text, Object program) {
        var e = assertThrows(IllegalStateException.class, () -> Server.make(TABLES).startAndDrop(program).close());
        assertTrue(e.getMessage().contains(text), e.getMessage());
    }
}
