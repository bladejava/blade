package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Pure;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Programs that would go wrong at a restart do not start, and are told the line and the fix. */
class RulesTest {
    static class Program {
        @Read(EVERYONE)
        int one() { return 1; }
    }

    static class Counter {
        int count;
    }

    static class Prices {
        final Map<String, Integer> cents = new HashMap<>();
    }

    private static Blade start(Object program) {
        return Server.make("create table note(text text not null)").startAndDrop(program);
    }

    private static void refused(String text, Object program) {
        var e = assertThrows(IllegalStateException.class, () -> start(program).close());
        assertTrue(e.getMessage().contains(text), e.getMessage());
    }

    @Test
    void fieldsThatCanChangeStopStartup() {
        refused(".count is not final", new Program() { int count; });
        refused(".names holds a ArrayList", new Program() { final List<String> names = new ArrayList<>(); });
        refused(".names holds a String[]", new Program() { final String[] names = {"a"}; });
        refused(".count holds a AtomicInteger", new Program() { final AtomicInteger count = new AtomicInteger(); });
        refused(".random holds a Random", new Program() { final Random random = new Random(); });
        refused(".text holds a StringBuilder", new Program() { final StringBuilder text = new StringBuilder(); });
        refused("Counter.count is not final", new Program() { final Counter counter = new Counter(); });
        refused("Prices.cents holds a HashMap", new Program() { final Prices prices = new Prices(); });
    }

    @Test
    void fixedValuesAndToolsAreFine() throws Exception {
        try (var blade = start(new Program() {
            final List<String> names = List.of("a", "b", "c");
            final Set<Integer> none = Set.of();
            final Map<String, Integer> cents = Map.of("small", 100, "large", 200);
            final Optional<String> greeting = Optional.empty();
            final HttpClient http = HttpClient.newHttpClient();
            final String missing = null;
        })) {
            assertEquals("1", TestSupport.get(blade.port(), "/api/program/one").body());
            assertEquals(Locale.ROOT, Locale.getDefault());
        }
    }

    // ---- Code

    static class Shop extends Program {
        void note(String text) { Db.run("insert into note values(?)", text); }

        boolean pay(String person) { return true; }

        String read(Path file) throws IOException { return Files.readString(file); }
    }

    /** Known to the body only as a Supplier. */
    static class Ticket implements Supplier<String> {
        @Override
        public String get() { return UUID.randomUUID().toString(); }
    }

    record Customer(String name) {
        boolean pay() { return true; }
    }

    static class Counted {
        static int calls;
        static final List<String> NAMES = new ArrayList<>();
    }

    @Test
    void theBodyOfAJobMayOnlyDecide() {
        refused("job calls Instant.now. After a restart the time is another one. Use job.now().",
                new Shop() { @Write(ADMIN) void job(Job job) { var at = Instant.now(); } });
        refused("Use job.now()", new Shop() { @Write(ADMIN) void job(Job job) { System.currentTimeMillis(); } });
        refused("Use job.now()", new Shop() { @Write(ADMIN) void job(Job job) { new Date(); } });
        refused("calls LocalDate.now", new Shop() { @Write(ADMIN) void job(Job job) { Optional.<LocalDate>empty().orElseGet(LocalDate::now); } });
        refused("Use job.key()", new Shop() { @Write(ADMIN) void job(Job job) { UUID.randomUUID(); } });
        refused("Use job.key()", new Shop() { @Write(ADMIN) void job(Job job) { Collections.shuffle(new ArrayList<>(List.of(1, 2))); } });
        refused("calls new Random", new Shop() { @Write(ADMIN) void job(Job job) { new Random(); } });
        refused("Use job.sleep", new Shop() { @Write(ADMIN) void job(Job job) throws Exception { Thread.sleep(1); } });
        refused("may only decide", new Shop() { @Write(ADMIN) void job(Job job) { System.getenv("HOME"); } });
        refused("may only decide", new Shop() { @Write(ADMIN) void job(Job job) { Thread.startVirtualThread(() -> { }); } });
        refused("may only decide", new Shop() { @Write(ADMIN) void job(Job job) { List.of(1).parallelStream().toList(); } });
        refused("calls HttpClient.newHttpClient", new Shop() { @Write(ADMIN) void job(Job job) { HttpClient.newHttpClient(); } });
        refused("calls Set.of. Its order changes", new Shop() { @Write(ADMIN) void job(Job job) { Set.of("a", "b"); } });
        refused("note calls Db.run. Move this to a method called through job.save", new Shop() { @Write(ADMIN) void job(Job job) { note("x"); } });
    }

    @Test
    void aMistakeIsFoundWhereverTheBodyLeads() {
        refused("RulesTest.java:", new Shop() { @Write(ADMIN) void job(Job job) { Instant.now(); } });
        refused("job calls Instant.now", new Shop() { @Write(ADMIN) void job(Job job) { List.of(1).forEach(i -> Instant.now()); } });
        refused("deep calls Instant.now", new Shop() {
            @Write(ADMIN) void job(Job job) { between(job); }
            void between(Job job) { if (job.ask("Go on?")) deep(); }
            void deep() { Instant.now(); }
        });
        refused("get calls UUID.randomUUID", new Shop() { @Write(ADMIN) void job(Job job) { Optional.<String>empty().orElseGet(new Ticket()); } });
        abstract class Base extends Shop {
            @Write(ADMIN) void job(Job job) { step(); }
            abstract void step();
        }
        refused("step calls Instant.now", new Base() { @Override void step() { Instant.now(); } });
        refused("Counted.calls is not final", new Shop() { @Write(ADMIN) void job(Job job) { Counted.calls++; } });
        refused("Counted.NAMES holds a ArrayList", new Shop() { @Read(EVERYONE) int names() { return Counted.NAMES.size(); } });

        var e = assertThrows(IllegalStateException.class, () -> start(new Shop() {
            @Write(ADMIN) void job(Job job) {
                Instant.now();
                note("x");
            }
        }).close());
        assertEquals(2, e.getMessage().lines().count(), "an agent fixes all mistakes in one go: " + e.getMessage());
    }

    @Test
    void aTransactionDoesNothingOutside() {
        refused("wish calls HttpClient.newHttpClient. A transaction that collides", new Shop() { @Write(EVERYONE) void wish() { HttpClient.newHttpClient(); } });
        refused("read calls Files.readString", new Shop() {
            @Write(ADMIN) void job(Job job, String file) { job.save(this::load, file); }
            String load(String file) throws IOException { return read(Path.of(file)); }
        });
        refused("wish calls Thread.sleep", new Shop() { @Write(EVERYONE) void wish() throws Exception { Thread.sleep(1); } });
    }

    @Test
    void aTransactionCannotUseTheWallClockInJavaOrSql() throws Exception {
        refused("Use Db.now() or SQL now()", new Shop() { @Write(EVERYONE) void wish() { Instant.now(); } });
        refused("Use Db.now() or SQL now()", new Shop() { @Write(EVERYONE) void wish() { LocalDate.now(); } });
        refused("Use Db.now() or SQL now()", new Shop() { @Write(EVERYONE) void wish() { System.currentTimeMillis(); } });
        refused("Use Db.now() or SQL now()", new Shop() {
            @Write(ADMIN) void job(Job job) { job.save(this::record); }
            void record() { Instant.now(); }
        });
        refused("Use now() instead", new Shop() { @Write(EVERYONE) Instant wish() { return Db.one(Instant.class, "select current_timestamp"); } });
        refused("Use now() instead", new Shop() { @Write(EVERYONE) void wish() { Db.run("insert into note values(localtimestamp::text)"); } });
        refused("Use now() instead", new Shop() { @Write(EVERYONE) Instant wish() { return Db.one(Instant.class, "select clock_timestamp()"); } });
        refused("Use now() instead", new Shop() { @Write(EVERYONE) Instant wish() { return Db.one(Instant.class, "select statement_timestamp()"); } });
        // A read may use any clock.
        try (var blade = start(new Shop() {
            @Read(EVERYONE) Instant wall() {
                Instant.now();
                LocalDate.now();
                System.currentTimeMillis();
                return Db.one(Instant.class, "select clock_timestamp()");
            }
        })) {
            assertEquals(200, TestSupport.get(blade.port(), "/api/rulesTest/wall").status);
        }
    }

    @Test
    void aPureMethodCanCallALibraryInATransactionAndInAJobBody() throws Exception {
        try (var blade = start(new Shop() {
            @Pure
            String compute(String name) {
                return Path.of(name).normalize().toString();
            }

            @Write(EVERYONE)
            String inTransaction(String name) {
                return compute(name);
            }

            @Write(ADMIN)
            String inJob(Job job, String name) {
                return compute(name);
            }
        })) {
            assertEquals("\"a/b\"", TestSupport.postJson(blade.port(), "/api/rulesTest/inTransaction", "{\"name\":\"a/./b\"}").body());
            assertEquals("\"c/d\"", TestSupport.postJob(blade.port(), "rulesTest/inJob", "{\"name\":\"c/./d\"}", "k1").body());
        }
    }

    @Test
    void jobSayCannotBeCalledDirectlyInAJobBody() {
        refused("calls Job.say. Move this to a method called through job.save", new Shop() {
            @Write(ADMIN) void job(Job job) { Job.say("k", "v"); }
        });
    }

    @Test
    void jobTakesOnlyMethodsOfTheProgram() {
        refused("gives job a lambda", new Shop() { @Write(ADMIN) void job(Job job, String person) { job.once(() -> pay(person)); } });
        refused("gives job a lambda or a method of a library", new Shop() { @Write(ADMIN) void job(Job job, String text) { job.save(text::trim); } });
        refused("gives job a method of a Customer", new Shop() { @Write(ADMIN) void job(Job job, Customer customer) { job.once(customer::pay); } });
        refused("keeps or passes on a method", new Shop() {
            @Write(ADMIN) void job(Job job, String person) {
                Job.Returns1<String, Boolean> pay = this::pay;
                job.once(pay, person);
            }
        });
        refused("keeps or passes on a method", new Shop() {
            @Write(ADMIN) void job(Job job) { twice(job, this::pay); }
            void twice(Job job, Job.Returns1<String, Boolean> pay) { job.once(pay, "Ann"); }
        });
        refused("keeps or passes on a method", new Shop() {
            @Write(ADMIN) void job(Job job, boolean kind) { job.once(kind ? this::pay : this::steal, "Ann"); }
            boolean steal(String person) { return false; }
        });
        refused("Parameter 'file' of ", new Shop() { @Write(ADMIN) void job(Job job) { job.retry(this::read, Path.of("x")); } });
    }

    enum Size { SMALL, LARGE }

    sealed interface Reply permits Yes, No {}

    record Yes(String text) implements Reply {}

    record No() implements Reply {}

    interface Greeting {
        String to(String name);
    }

    static class Mailer {
        void send(String person) { Thread.yield(); }
    }

    @Test
    void ordinaryCodeIsFine() throws Exception {
        try (var blade = start(new Shop() {
            final Mailer mailer = new Mailer();
            final Greeting greeting = name -> "Dear " + name;

            @Write(ADMIN)
            String job(Job job, List<String> people, Size size) {
                var totals = new LinkedHashMap<String, BigDecimal>();
                for (var person : people) totals.merge(person, new BigDecimal("1.50").setScale(1, RoundingMode.DOWN), BigDecimal::add);
                var day = LocalDate.ofInstant(job.now(), ZoneOffset.UTC).plusDays(switch (size) { case SMALL -> 1; case LARGE -> 7; });
                var text = day.format(DateTimeFormatter.ISO_DATE).length() + " " + totals.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey(Comparator.reverseOrder())).map(Object::toString).collect(Collectors.joining(", "));
                System.out.println("printed again after a restart, which hurts nobody");
                people.forEach(person -> job.once(mailer::send, person));
                if (job.once(this::pay, job.save(this::first, people))) job.save(this::note, text);
                try {
                    Integer.parseInt(text);
                } catch (NumberFormatException e) {
                    text = String.format("%s!", text);
                }
                return switch (reply(text)) {
                    case Yes yes -> greeting.to(yes.text());
                    case No() -> throw new UncheckedIOException(new IOException("no"));
                };
            }

            Reply reply(String text) { return text.isBlank() ? new No() : new Yes(text.strip()); }

            String first(List<String> people) { return people.getFirst(); }

            @Write(EVERYONE)
            int wish() {
                note(UUID.randomUUID() + " " + Db.now() + Set.of(1, 2) + ThreadLocalRandom.current().nextInt());
                return Db.one(int.class, "select count(*) from note");
            }

            @Read(EVERYONE)
            long seconds() throws Exception { return Files.size(Path.of("pom.xml")) > 0 ? 1 : 0; }
        })) {
            assertEquals("\"Dear 10 Bob=1.5, Ann=1.5!\"", TestSupport.postJob(blade.port(), "rulesTest/job", "{\"people\":[\"Ann\",\"Bob\"],\"size\":\"LARGE\"}", "a").body());
            assertEquals("2", TestSupport.postJson(blade.port(), "/api/rulesTest/wish", "{}").body());
        }
    }
}
