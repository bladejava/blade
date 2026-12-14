package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Json;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SQL and tables, against a real Postgres. */
class DbTest {
    enum Size { SMALL, LARGE }

    record Thing(String name, int count, long many, double weight, boolean good, BigDecimal price, Size size, LocalDate day, Instant madeAt, UUID id,
                 Optional<String> note) {}

    private static final String THING = """
            create table thing(name text not null, count int not null, many bigint not null, weight float8 not null, good boolean not null,
                price numeric not null, size text not null, day date not null, made_at timestamptz not null, id uuid not null, note text)""";

    static class Things {
        @Write(EVERYONE)
        Thing add(Thing thing) {
            return Db.one(Thing.class, "insert into thing values(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning *", thing.name(), thing.count(), thing.many(),
                    thing.weight(), thing.good(), thing.price(), thing.size(), thing.day(), thing.madeAt(), thing.id(), thing.note());
        }

        @Read(EVERYONE)
        List<String> named(List<String> names) {
            return Db.list(String.class, "select name from thing where name = any(?) order by name", names);
        }

        @Read(EVERYONE)
        Thing thing(String name) {
            return Db.one(Thing.class, "select * from thing where name = ?", name);
        }
    }

    @Test
    void everyValueComesBackAsItWas() throws Exception {
        try (var blade = Server.make(THING).startAndDrop(new Things())) {
            var ann = thing("Ann \\\"{,'");
            assertEquals(ann, post(blade, "things/add", "{\"thing\":" + ann + "}"));
            post(blade, "things/add", "{\"thing\":" + thing("Bob") + "}");
            assertEquals("[\"Bob\"]", TestSupport.get(blade.port(), "/api/things/named?names=Bob&names=Cid").body());
            TestSupport.assertErrorJson(TestSupport.get(blade.port(), "/api/things/thing?name=Cid"), 404, "");
        }
    }

    private static String thing(String name) {
        return "{\"name\":\"" + name + "\",\"count\":-1,\"many\":9007199254740991,\"weight\":0.1,\"good\":true,\"price\":\"1.50\",\"size\":\"LARGE\","
                + "\"day\":\"2026-12-09\",\"madeAt\":\"2026-12-09T01:02:03.456789Z\",\"id\":\"123e4567-e89b-12d3-a456-426614174000\",\"note\":null}";
    }

    @Test
    void sqlThatDoesNotFitTheTablesStopsStartup() {
        refused("column \"nam\" does not exist", new Object() { @Read(EVERYONE) List<String> a() { return Db.list(String.class, "select nam from thing"); } });
        refused("relation \"things\" does not exist", new Object() { @Read(EVERYONE) List<String> a() { return Db.list(String.class, "select name from things"); } });
        refused("has 1 ? but gets 0 values", new Object() { @Read(EVERYONE) List<String> a() { return Db.list(String.class, "select name from thing where name = ?"); } });
        refused("The record has 'many'", new Object() { @Read(EVERYONE) List<Thing> a() { return Db.list(Thing.class, "select name, count from thing"); } });
        refused("count", new Object() { @Read(EVERYONE) List<Integer> a() { return Db.list(Integer.class, "select count::text from thing"); } });
        refused("blade_", new Object() { @Read(EVERYONE) List<String> a() { return Db.list(String.class, "select hash from blade_session"); } });
    }

    private static void refused(String text, Object program) {
        var e = assertThrows(IllegalStateException.class, () -> Server.make(THING).startAndDrop(program).close());
        assertTrue(e.getMessage().contains(text), e.getMessage());
        assertTrue(e.getMessage().contains("DbTest.java:"), e.getMessage());
    }

    static class Notes {
        @Write(EVERYONE)
        int add(String text) {
            Db.run("insert into note(text) values(?)", text);
            if (text.equals("bad")) throw new Problem("Not this one");
            return Db.one(int.class, "select count(*)::int from note");
        }

        @Write(EVERYONE)
        String addUnique(String text) {
            if (!Db.list(String.class, "select text from note where text = ?", text).isEmpty()) throw new Problem("It is taken");
            Db.run("insert into note(text) values(?)", text);
            return text;
        }

        @Write(EVERYONE)
        String hideAFailure() {
            Db.run("insert into note(text) values('half')");
            try {
                Db.run("insert into note(text) values(?)", Optional.empty());
            } catch (IllegalStateException e) {
                // What an agent writes to make an error go away.
            }
            return "all good";
        }

        @Read(EVERYONE)
        List<String> writeInARead() { return Db.list(String.class, "insert into note(text) values('x') returning text"); }

        @Read(EVERYONE)
        List<String> notes() { return Db.list(String.class, "select text from note order by text"); }
    }

    @Test
    void aWriteThatFailsChangesNothingAndAReadCannotWrite() throws Exception {
        try (var blade = Server.make("create table note(text text not null unique)").startAndDrop(new Notes())) {
            assertEquals("1", post(blade, "notes/add", "{\"text\":\"a\"}"));
            TestSupport.assertErrorJson(TestSupport.postJson(blade.port(), "/api/notes/add", "{\"text\":\"bad\"}"), 400, "Not this one");
            assertEquals(500, TestSupport.postJson(blade.port(), "/api/notes/hideAFailure", "{}").status);
            assertEquals(500, TestSupport.get(blade.port(), "/api/notes/writeInARead").status);
            TestSupport.assertErrorJson(TestSupport.postJson(blade.port(), "/api/notes/addUnique", "{\"text\":\"a\"}"), 400, "It is taken");
            assertEquals("[\"a\"]", TestSupport.get(blade.port(), "/api/notes/notes").body());
        }
    }

    static class Seats {
        @Write(EVERYONE)
        int take(String seat, int price) { return Db.run("insert into seat values(?, ?)", seat, price); }

        @Write(EVERYONE)
        long takeOnTheSecondTry(String seat) {
            long tries = Db.one(Long.class, "select nextval('tries')"); // a sequence is not rolled back
            Db.run("insert into seat values(?, 1)", seat);
            if (tries == 1) Db.run("insert into seat values(?, 1)", seat); // as if another one took it in between
            return tries;
        }

        @Read(EVERYONE)
        int price(String seat) { return Db.one(Integer.class, "select price from seat where seat = ?", seat); }

        @Write(EVERYONE)
        void full() { throw Problem.conflict("The room is full").code("room_full"); }
    }

    @Test
    void whatTheDatabaseRefusesIsAProblemTheCallerCanRead() throws Exception {
        try (var blade = Server.make("create table seat(seat text primary key, price int not null check (price > 0)); create sequence tries").startAndDrop(new Seats())) {
            post(blade, "seats/take", "{\"seat\":\"A1\",\"price\":5}");
            refused(409, Map.of("error", "This seat is taken", "code", "duplicate", "field", "seat"),
                    TestSupport.postJson(blade.port(), "/api/seats/take", "{\"seat\":\"A1\",\"price\":6}"));
            refused(400, Map.of("error", "This price is not allowed", "code", "invalid", "field", "price"),
                    TestSupport.postJson(blade.port(), "/api/seats/take", "{\"seat\":\"B1\",\"price\":0}"));
            refused(404, Map.of("error", "Not found", "code", "not_found"), TestSupport.get(blade.port(), "/api/seats/price?seat=B1"));
            refused(409, Map.of("error", "The room is full", "code", "room_full"), TestSupport.postJson(blade.port(), "/api/seats/full", "{}"));
            assertEquals("2", post(blade, "seats/takeOnTheSecondTry", "{\"seat\":\"C1\"}"), "a duplicate runs the write once more");
        }
    }

    private static void refused(int status, Map<String, Object> body, TestSupport.RawResponse reply) {
        assertEquals(status, reply.status, reply.body());
        assertEquals(body, reply.jsonObject());
    }

    // ---- Changing the tables

    @Test
    void changesRunOnceAndOldOnesStay() throws Exception {
        var database = Server.make("create table note(text text not null unique)");
        try {
            try (var blade = database.run(new Notes())) {
                post(blade, "notes/add", "{\"text\":\"a\"}");
            }
            try (var blade = database.changes("create table note(text text not null unique)", "insert into note values('b')").run(new Notes())) {
                assertEquals("[\"a\",\"b\"]", TestSupport.get(blade.port(), "/api/notes/notes").body());
            }
            fails("db/001.sql has already run", database.changes("create table note(text text not null)"));
            fails("db/003.sql failed: ERROR: table \"nothing\" does not exist", database.changes("create table note(text text not null unique)",
                    "insert into note values('b')", "create table half(id int); drop table nothing"));
            try (var blade = database.changes("create table note(text text not null unique)").run(new Notes())) { // an older version after a rollback
                assertEquals("[\"a\",\"b\"]", TestSupport.get(blade.port(), "/api/notes/notes").body());
            }
        } finally {
            database.drop();
        }
    }

    @Test
    void aReleaseCannotTakeAwayWhatTheRunningVersionUses() throws Exception {
        var database = Server.make("create table note(text text not null unique)");
        try (var running = database.run(new Notes())) {
            var rename = "alter table note rename text to body";
            fails("db/002.sql would break the version that is running now", database.changes("create table note(text text not null unique)", rename), new Object() {
                @Read(EVERYONE)
                List<String> bodies() { return Db.list(String.class, "select body from note"); }
            });
            assertEquals("1", post(running, "notes/add", "{\"text\":\"a\"}"));
        } finally {
            database.drop();
        }
    }

    private static void fails(String text, Server database) {
        fails(text, database, new Notes());
    }

    private static void fails(String text, Server database, Object program) {
        var e = assertThrows(IllegalStateException.class, () -> database.run(program).close());
        assertTrue(e.getMessage().contains(text), e.getMessage());
    }

    private static String post(Blade blade, String action, String json) throws Exception {
        var reply = TestSupport.postJson(blade.port(), "/api/" + action, json);
        assertEquals(200, reply.status, reply.body());
        return reply.body();
    }

    // ---- Map, Json, jsonb and array columns

    record Meta(String label, int rank) {}

    record Rich(long id, Map<String, Integer> counts, Json raw, Meta meta, List<String> tags, List<Integer> scores) {}

    static class RichItems {
        @Write(EVERYONE)
        Rich add(Map<String, Integer> counts, Json raw, Meta meta, List<String> tags, List<Integer> scores) {
            return Db.one(Rich.class,
                    "insert into rich(counts, raw, meta, tags, scores) values(?, ?, ?, ?, ?) returning id, counts, raw, meta, tags, scores",
                    counts, raw, meta, tags, scores);
        }

        @Read(EVERYONE)
        Rich get(long id) {
            return Db.one(Rich.class, "select id, counts, raw, meta, tags, scores from rich where id = ?", id);
        }
    }

    @Test
    void mapJsonJsonbAndArrayColumnsRoundTripThroughPostgres() throws Exception {
        var schema = "create table rich(id bigint generated always as identity primary key, counts jsonb not null, raw jsonb not null, meta jsonb not null, tags text[] not null, scores int[] not null)";
        try (var blade = Server.make(schema).startAndDrop(new RichItems())) {
            var body = "{\"counts\":{\"a\":1,\"b\":2},\"raw\":{\"nested\":[true,null,\"x\"]},\"meta\":{\"label\":\"vip\",\"rank\":5},\"tags\":[\"hot\",\"new\"],\"scores\":[10,20]}";
            var added = post(blade, "richItems/add", body);
            assertEquals("{\"id\":1,\"counts\":{\"a\":1,\"b\":2},\"raw\":{\"nested\":[true,null,\"x\"]},\"meta\":{\"label\":\"vip\",\"rank\":5},\"tags\":[\"hot\",\"new\"],\"scores\":[10,20]}", added);
            assertEquals(added, TestSupport.get(blade.port(), "/api/richItems/get?id=1").body());
        }
    }

    // ---- Optional SQL parts {...}

    record Room(String name, String city, int price, Json data) {}

    static class Rooms {
        @Write(EVERYONE)
        void add(String name, String city, int price) {
            Db.run("insert into room(name, city, price, data) values(?, ?, ?, '{}'::jsonb)", name, city, price);
        }

        @Read(EVERYONE)
        List<String> search(Optional<String> city, Optional<Integer> maxPrice, boolean cheapestFirst) {
            return Db.list(String.class, """
                    select name from room
                    where data = '{}'::jsonb -- {not a block}
                      /* {also not a block} */
                      and name <> $q${not a block}$q$
                      {and city = ?}
                      {and price <= ?}
                    {order by price asc, name asc}""", city, maxPrice, cheapestFirst);
        }

        @Read(EVERYONE)
        List<String> inRange(Optional<Integer> minPrice, Optional<Integer> maxPrice) {
            return Db.list(String.class, "select name from room where true {and price between ? and ?} order by name", minPrice, maxPrice);
        }
    }

    @Test
    void optionalSqlPartsAreIncludedOrLeftOutAndPreparedAtStartup() throws Exception {
        var schema = "create table room(name text not null, city text not null, price int not null, data jsonb not null default '{}'::jsonb)";
        try (var blade = Server.make(schema).startAndDrop(new Rooms())) {
            TestSupport.postJson(blade.port(), "/api/rooms/add", "{\"name\":\"B\",\"city\":\"Oslo\",\"price\":200}");
            TestSupport.postJson(blade.port(), "/api/rooms/add", "{\"name\":\"A\",\"city\":\"Oslo\",\"price\":100}");
            TestSupport.postJson(blade.port(), "/api/rooms/add", "{\"name\":\"C\",\"city\":\"Bergen\",\"price\":50}");

            assertEquals("[\"C\",\"A\",\"B\"]", TestSupport.get(blade.port(), "/api/rooms/search?cheapestFirst=true").body());
            assertEquals("[\"A\",\"B\"]", TestSupport.get(blade.port(), "/api/rooms/search?city=Oslo&cheapestFirst=true").body());
            assertEquals("[\"A\"]", TestSupport.get(blade.port(), "/api/rooms/search?city=Oslo&maxPrice=150&cheapestFirst=true").body());
            assertEquals("[\"A\",\"B\",\"C\"]", TestSupport.get(blade.port(), "/api/rooms/inRange").body());
            assertEquals("[\"A\",\"C\"]", TestSupport.get(blade.port(), "/api/rooms/inRange?minPrice=50&maxPrice=100").body());
            assertEquals(500, TestSupport.get(blade.port(), "/api/rooms/inRange?minPrice=50").status);
        }

        // Startup prepares all-omitted, each-one, and all-kept.
        var badColumnInOptional = assertThrows(IllegalStateException.class, () -> Server.make(schema).startAndDrop(new Object() {
            @Read(EVERYONE) List<String> a(Optional<String> x) { return Db.list(String.class, "select name from room where true {and nope = ?}", x); }
        }).close());
        assertTrue(badColumnInOptional.getMessage().contains("nope"), badColumnInOptional.getMessage());

        var conflictingOptionals = assertThrows(IllegalStateException.class, () -> Server.make(schema).startAndDrop(new Object() {
            @Read(EVERYONE) List<String> a(boolean x, boolean y) {
                return Db.list(String.class, "select name from room {order by name} {order by price}", x, y);
            }
        }).close());
        assertTrue(conflictingOptionals.getMessage().contains("syntax error"), conflictingOptionals.getMessage());

        var nestedBraces = assertThrows(IllegalStateException.class, () -> Server.make(schema).startAndDrop(new Object() {
            @Read(EVERYONE) List<String> a(boolean x) { return Db.list(String.class, "select name from room {where {true}}", x); }
        }).close());
        assertTrue(nestedBraces.getMessage().contains("nested"), nestedBraces.getMessage());

        var unclosedBrace = assertThrows(IllegalStateException.class, () -> Server.make(schema).startAndDrop(new Object() {
            @Read(EVERYONE) List<String> a(boolean x) { return Db.list(String.class, "select name from room {order by name", x); }
        }).close());
        assertTrue(unclosedBrace.getMessage().contains("Unclosed"), unclosedBrace.getMessage());

        var wrongCount = assertThrows(IllegalStateException.class, () -> Server.make(schema).startAndDrop(new Object() {
            @Read(EVERYONE) List<String> a() { return Db.list(String.class, "select name from room {order by name}"); }
        }).close());
        assertTrue(wrongCount.getMessage().contains("expects 1 values"), wrongCount.getMessage());
    }

    // ---- Data-destroying migrations

    @Test
    void aMigrationThatWouldDestroyDataStopsUnlessForced() throws Exception {
        var init = "create table note(text text not null unique, extra text)";
        var database = Server.make(init);
        try {
            // Empty table: drop column / truncate allowed because 0 rows would be lost.
            try (var blade = database.run(new Notes())) {
                post(blade, "notes/add", "{\"text\":\"keep\"}");
                try (var db = java.sql.DriverManager.getConnection(database.jdbc()); var s = db.createStatement()) {
                    s.executeUpdate("update note set extra = 'hello'");
                }
            }
            fails("would destroy data: drop table note loses 1 rows", database.changes(init, "drop table note"));
            fails("would destroy data: truncate note loses 1 rows", database.changes(init, "truncate note"));
            fails("would destroy data: delete without where from note loses 1 rows", database.changes(init, "delete from note"));
            fails("would destroy data: update without where of note loses 1 rows", database.changes(init, "update note set extra = null"));
            fails("would destroy data: drop column note.extra loses the values in 1 rows", database.changes(init, "alter table note drop column extra"));
            fails("would destroy data: alter column note.extra type loses the values in 1 rows", database.changes(init, "alter table note alter column extra type varchar(10)"));

            // delete/update WITH where is allowed.
            try (var blade = database.changes(init, "update note set extra = 'ok' where text = 'keep'").run(new Notes())) {
                assertEquals("[\"keep\"]", TestSupport.get(blade.port(), "/api/notes/notes").body());
            }
            // BLADE_FORCE_DB (force) lets that one file through.
            try (var blade = database.changes(init, "update note set extra = 'ok' where text = 'keep'", "alter table note drop column extra")
                    .force("003.sql").run(new Notes())) {
                assertEquals("[\"keep\"]", TestSupport.get(blade.port(), "/api/notes/notes").body());
            }
        } finally {
            database.drop();
        }
    }

    /** Postgres says what a file did, so it does not matter how it is written. */
    @Test
    void dataCannotBeDestroyedInAnotherWayOfWritingIt() throws Exception {
        var init = "create table note(text text not null unique, extra text); create table other(id int); "
                + "create table part(id int) partition by range (id); create table part_1 partition of part for values from (0) to (9); "
                + "create schema old; create table old.thing(id int); create function wipe() returns void language sql as 'delete from note'";
        var database = Server.make(init);
        try {
            database.run(new Notes()).close();
            database.sql("insert into note values('a', 'x'), ('b', 'y'); insert into other values(1); insert into part values(1); insert into old.thing values(1)");
            for (var sql : List.of(
                    "with gone as (delete from note returning 1) select 1",
                    "with gone as (delete from note returning 1) insert into other select 1 from gone",
                    "create table archive as with gone as (delete from note returning *) select * from gone",
                    "delete from note where true",
                    "delete from note where exists (select from other where id = 1)",
                    "delete from note using other where other.id = 1",
                    "/* tidy */ delete /* where */ from note -- where text = 'a'",
                    "delete from only \"note\" as n",
                    "delete from note returning (select 1 where true)")) {
                fails("delete without where from note loses 2 rows", database.changes(init, sql));
            }
            for (var sql : List.of(
                    "update note set extra = (select 'z' where true)",
                    "update note set extra = 'where'",
                    "update note set extra = s.id from (select id from other where id = 1) s",
                    "with w as (update note set extra = null returning 1) select count(*) from w where true")) {
                fails("update without where of note loses 2 rows", database.changes(init, sql));
            }
            fails("merge without a condition into note loses 2 rows",
                    database.changes(init, "merge into note using other on true when matched then delete"));
            for (var sql : List.of(
                    "do $$ begin delete from note where text = 'a'; delete from note where text = 'b'; end $$",
                    "do $$ begin execute 'upd' || 'ate note set extra = null'; end $$",
                    "select wipe()",
                    "insert into other select 1 from wipe()")) {
                fails("note, and Blade cannot see which", database.changes(init, sql));
            }
            fails("truncate note loses 2 rows", database.changes(init, "do $$ begin truncate note; insert into note values('c', 'c'); end $$"));
            fails("truncate part_1 loses 1 rows", database.changes(init, "truncate part"));
            fails("drop table old.thing loses 1 rows", database.changes(init, "drop schema old cascade"));
            fails("drop table old loses 2 rows", database.changes(init, "alter table note rename to old; create table note(text text, extra text); drop table old"));
            fails("drop column note.extra loses the values in 2 rows", database.changes(init, "alter table note add x int, drop extra cascade"));
            fails("alter column note.extra type loses the values in 2 rows", database.changes(init, "alter table note alter extra type text using null"));
            // All of it, because BLADE_FORCE_DB lets all of it through.
            fails("drop column note.extra loses the values in 2 rows; truncate other loses 1 rows",
                    database.changes(init, "alter table note drop extra; truncate other"));
            for (var sql : List.of("delete from note; commit", "begin; drop table note; end", "/* x */ rollback")) {
                fails("is one transaction", database.changes(init, sql));
                fails("is one transaction", database.changes(init, sql).force("002.sql"));
            }
            database.force("none");
            // Nothing of all that is left, and what says which rows it means goes through.
            try (var blade = database.changes(init, """
                    alter table note add price int, add at timestamptz default clock_timestamp();
                    update note set price = 1 where price is null;
                    update note set price = other.id from other where other.id = note.price;
                    delete from note where text not in (select 'a' union all select 'b');
                    delete from part where id = 5;
                    insert into note values('a') on conflict (text) do update set price = 3;
                    merge into note using other on note.price = other.id when matched then update set price = 4;
                    create table scratch(id int); insert into scratch values(1); delete from scratch; drop table scratch;
                    do $$ begin insert into other values(2); end $$;
                    create index on note(price);
                    create function f() returns int language sql begin atomic select 1; select 2; end""").run(new Notes())) {
                assertEquals("[\"a\",\"b\"]", TestSupport.get(blade.port(), "/api/notes/notes").body());
            }
        } finally {
            database.drop();
        }
    }

    @Test
    void aNewDatabaseHasNothingToLose() {
        var database = Server.make("create table note(text text not null unique); insert into note values('sample')", "delete from note");
        try (var blade = database.run(new Notes())) {
            assertEquals("[]", blade.as(blade.signIn("Admin")).call(Notes::notes).toString());
        } finally {
            database.drop();
        }
    }

    @Test
    void aNewColumnThatTheRunningVersionCannotFillIsRefused() {
        var init = "create table note(text text not null unique)";
        for (var sql : List.of("alter table note add price int not null", "alter table note add price int; alter table note alter price set not null",
                "do $$ begin alter table note add price int not null; end $$")) {
            var database = Server.make(init);
            try (var running = database.run(new Notes())) {
                fails("note.price is not null and has no default", database.changes(init, sql));
                database.changes(init, sql).force("002.sql").run(new Notes()).close();
            } finally {
                database.drop();
            }
            // With no version running, nothing can break: a check, a test or a new server needs no BLADE_FORCE_DB.
            var empty = Server.make(init, sql);
            empty.run(new Notes()).close();
            empty.drop();
        }
        for (var sql : List.of("alter table note add price int not null default 0", "alter table note add id bigint generated always as identity",
                "alter table note add n serial", "alter table note add upper text not null generated always as (upper(text)) stored",
                "create table more(id int not null)")) {
            var database = Server.make(init, sql);
            database.run(new Notes()).close();
            database.drop();
        }
    }

    // ---- Db.now() and users/logins views

    record TimePair(Instant javaNow, Instant sqlNow) {}

    record LoginRow(long userId, String name, String login, String loginId) {}

    static class ClockAndViews {
        @Write(EVERYONE)
        TimePair times() {
            return new TimePair(Db.now(), Db.one(Instant.class, "select now()"));
        }

        @Read(EVERYONE)
        List<LoginRow> allLogins() {
            return Db.list(LoginRow.class, "select u.id as user_id, u.name, l.login, l.login_id from users u join logins l on l.user_id = u.id order by u.id");
        }
    }

    @Test
    void dbNowMatchesSqlNowAndMovesWithTheTestClock() {
        try (var blade = Server.start(new ClockAndViews())) {
            var admin = blade.signIn("Admin");
            var t1 = blade.as(admin).call(ClockAndViews::times);
            assertEquals(t1.sqlNow(), t1.javaNow());
            blade.advance(Duration.ofHours(5));
            var t2 = blade.as(admin).call(ClockAndViews::times);
            assertEquals(t2.sqlNow(), t2.javaNow());
            assertTrue(Duration.between(t1.javaNow(), t2.javaNow()).toHours() >= 5);
        }
    }

    @Test
    void theUsersAndLoginsViewsCanBeReadAndJoined() {
        try (var blade = Server.start(new ClockAndViews())) {
            var ann = blade.signIn("Ann");
            var rows = blade.as(ann).call(ClockAndViews::allLogins);
            assertTrue(rows.stream().anyMatch(r -> r.name().equals("Ann") && r.login().equals("password") && r.loginId().equals("ann@example.com")),
                    rows.toString());
        }
    }

    static class Slow {
        @Read(EVERYONE)
        int sleep(double seconds) {
            return Db.one(Integer.class, "select 1 from pg_sleep(?)", seconds);
        }
    }

    @Test
    void aStatementThatTakesTooLongEndsAndItsConnectionServesTheNext() throws Exception {
        try (var blade = Server.make().env(Map.of("BLADE_DB_STATEMENT_SECONDS", "1", "BLADE_DB_CONNECTIONS", "1")).startAndDrop(new Slow())) {
            long start = System.nanoTime();
            var slow = TestSupport.get(blade.port(), "/api/slow/sleep?seconds=60");
            assertTrue(slow.status >= 500, slow.status + " " + slow.body());
            assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 10, "it waited for the sleep");
            assertEquals("1", TestSupport.get(blade.port(), "/api/slow/sleep?seconds=0").body());
        }
    }

    @Test
    void bladeDbConnectionsSizesThePoolAndAWrongOneStopsStartup() throws Exception {
        try (var blade = Server.make().env(Map.of("BLADE_DB_CONNECTIONS", "1")).startAndDrop(new Slow());
                var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            long start = System.nanoTime();
            var calls = java.util.stream.IntStream.range(0, 2)
                    .mapToObj(_ -> pool.submit(() -> TestSupport.get(blade.port(), "/api/slow/sleep?seconds=1").body())).toList();
            for (var call : calls) assertEquals("1", call.get());
            assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() >= 2000, "two sleeps took turns on one connection");
        }
        for (var bad : List.of("0", "-1", "abc", "1001")) {
            var e = assertThrows(IllegalStateException.class,
                    () -> Server.make().env(Map.of("BLADE_DB_CONNECTIONS", bad)).startAndDrop(new Slow()).close());
            assertTrue(e.getMessage().contains("BLADE_DB_CONNECTIONS"), e.getMessage());
        }
        for (var bad : List.of("-1", "1.5")) {
            var e = assertThrows(IllegalStateException.class,
                    () -> Server.make().env(Map.of("BLADE_DB_STATEMENT_SECONDS", bad)).startAndDrop(new Slow()).close());
            assertTrue(e.getMessage().contains("BLADE_DB_STATEMENT_SECONDS"), e.getMessage());
        }
    }
}
