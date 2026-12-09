package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Two servers, one of which is killed again and again while people order. -Dblade.kills=30 is the gate of the contract. */
class KillTest {
    private static final String TABLE = "create table orders(id int primary key, state text not null, receipt text, mails int not null default 0)";
    private static final int KILLS = Integer.getInteger("blade.kills", 1);
    private static final Duration LIMIT = Duration.ofSeconds(30);

    // ---- The program

    static final class Shop {
        private final Bank bank;

        Shop(Bank bank) {
            this.bank = bank;
        }

        @Write(ADMIN)
        String order(Job job, int id) {
            job.save(this::begin, id);
            var receipt = job.once(bank::pay, id);
            job.retry(bank::mail, id, job.key());
            job.sleep(Duration.ofMillis(300));
            return job.save(this::finish, id, receipt);
        }

        void begin(int id) {
            Db.run("insert into orders(id, state) values(?, 'BEGUN')", id);
        }

        String finish(int id, String receipt) {
            Db.run("update orders set state = 'PAID', receipt = ?, mails = mails + 1 where id = ?", receipt, id);
            return receipt;
        }
    }

    record Bank(String url) {
        String pay(int id) throws Exception {
            return send("/pay?" + id);
        }

        void mail(int id, String key) throws Exception {
            send("/mail?" + id + "=" + key);
        }

        private String send(String path) throws Exception {
            try (var http = HttpClient.newHttpClient()) {
                return http.send(HttpRequest.newBuilder(URI.create(url + path)).build(), BodyHandlers.ofString()).body();
            }
        }
    }

    /** One of the two servers, as a process of its own. */
    public static void main(String... arguments) {
        var blade = Server.on(arguments[0]).changes(TABLE).run(new Shop(new Bank(arguments[1])));
        System.out.println(blade.port() + " " + Server.admin(blade.port()).orElseThrow()); // the first to sign in, so an admin
    }

    // ---- The test

    private record Running(Process process, Client client, String id) {}

    private final Map<Integer, AtomicInteger> payments = new ConcurrentHashMap<>();
    private final Map<Integer, Set<String>> mailKeys = new ConcurrentHashMap<>();

    @Test
    void aServerThatDiesPaysNobodyTwiceAndLosesNoJob() throws Exception {
        var bank = bank();
        var database = Server.make();
        var servers = new ConcurrentHashMap<Integer, Running>();
        var random = new Random();
        var longest = Duration.ZERO;
        int interrupted = 0;
        try (var db = DriverManager.getConnection(database.jdbc())) {
            var address = "http://127.0.0.1:" + bank.getAddress().getPort();
            for (int i = 0; i < 2; i++) servers.put(i, start(database.url(), address, db));
            var orders = new Orders(servers);
            for (int kill = 1; kill <= KILLS; kill++) {
                Thread.sleep(500 + random.nextInt(2500));
                int which = random.nextInt(2);
                var victim = servers.get(which);
                victim.process.destroyForcibly().waitFor();
                long killed = System.nanoTime();
                var left = strings(db, "select id || ' ' || claim from blade_job where owner = '" + victim.id + "'");
                servers.put(which, start(database.url(), address, db));
                while (!left.isEmpty() && !strings(db, "select id from blade_job where owner = '" + victim.id + "'").isEmpty()) {
                    assertTrue(since(killed).compareTo(LIMIT) < 0, "Nobody took the jobs of the dead server in 30 seconds");
                    sayWhatHappened(db, servers.get(which).client);
                    Thread.sleep(50);
                }
                // Taken is not enough: each has to get somewhere, or say that it needs a person.
                for (var job : left) {
                    var id = job.split(" ")[0];
                    while (strings(db, "select id from blade_job where id = " + id + " and (state in ('DONE', 'STUCK', 'SLEEPING') or claim > " + job.split(" ")[1] + ")").isEmpty()) {
                        assertTrue(since(killed).compareTo(LIMIT) < 0, "Job " + id + " did not go on in 30 seconds");
                        Thread.sleep(50);
                    }
                }
                var took = since(killed);
                interrupted += left.size();
                if (!left.isEmpty() && took.compareTo(longest) > 0) longest = took;
                System.out.printf("kill %d: %d jobs were running there, all went on after %.1f s%n", kill, left.size(), took.toMillis() / 1000.0);
            }
            orders.stop();
            var deadline = System.nanoTime() + Duration.ofMinutes(4).toNanos(); // "not happened" can be said after two
            while (!strings(db, "select id from blade_job where state not in ('DONE', 'FAILED')").isEmpty()) {
                assertTrue(System.nanoTime() < deadline, () -> "Not over: " + strings(db, "select id || ' ' || state || ' ' || coalesce(reason, '') from blade_job where state <> 'DONE'"));
                sayWhatHappened(db, servers.get(0).client);
                Thread.sleep(200);
            }
            System.out.printf("%d kills, %d orders, %d jobs interrupted, longest wait %.1f s, %d times a person was asked%n",
                    KILLS, orders.count.get(), interrupted, longest.toMillis() / 1000.0, asked.size());
            assertEquals(List.of(), List.copyOf(orders.failures));
            assertEquals(List.of(String.valueOf(orders.count.get())), strings(db, "select count(*) from blade_job where state = 'DONE'"));
            assertEquals(List.of(String.valueOf(orders.count.get())), strings(db, "select count(*) from orders where state = 'PAID' and mails = 1"));
            assertEquals(orders.count.get(), payments.size());
            payments.forEach((id, times) -> assertEquals(1, times.get(), "payments for order " + id));
            mailKeys.forEach((id, keys) -> assertEquals(1, keys.size(), "different keys for order " + id));
        } finally {
            servers.values().forEach(server -> server.process.destroyForcibly());
            bank.stop(0);
            Thread.sleep(200);
            database.drop();
        }
    }

    private final Set<String> asked = ConcurrentHashMap.newKeySet();

    /** A person looks at the bank and tells the truth. */
    private void sayWhatHappened(Connection db, Client admin) {
        for (var row : strings(db, "select id || ' ' || (input::jsonb ->> 'id') || ' ' || (not_before <= now()) from blade_job where cure = 'SAY_IF_IT_HAPPENED'")) {
            var parts = row.split(" ");
            asked.add(parts[0]);
            int order = Integer.parseInt(parts[1]);
            if (payments.containsKey(order)) tell(admin, parts[0], "{\"happened\":true,\"result\":\"receipt " + order + "\"}");
            else if (parts[2].equals("true")) tell(admin, parts[0], "{\"happened\":false}");
        }
    }

    private static void tell(Client admin, String job, String json) {
        assertEquals(new Client.Reply(204, ""), admin.post("/api/blade/jobs/" + job, json));
    }

    /** People who order all the time, and ask again at the other server with the same key when one goes away. */
    private static final class Orders {
        private final AtomicInteger count = new AtomicInteger();
        private final Queue<String> failures = new ConcurrentLinkedQueue<>();
        private final List<Thread> threads = new ArrayList<>();
        private volatile boolean stopped;

        Orders(Map<Integer, Running> servers) {
            for (int i = 0; i < 32; i++) {
                threads.add(Thread.startVirtualThread(() -> {
                    while (!stopped) {
                        int id = count.incrementAndGet();
                        while (!order(servers, id)) pause(100);
                        pause(100);
                    }
                }));
            }
        }

        private boolean order(Map<Integer, Running> servers, int id) {
            try {
                var reply = servers.get(ThreadLocalRandom.current().nextInt(2)).client.post("/api/shop/order", "{\"id\":" + id + "}", "order " + id);
                if (reply.status() == 503) return false;
                if (reply.status() != 200 && reply.status() != 202) failures.add(id + ": " + reply);
                return true;
            } catch (UncheckedIOException e) {
                return false;
            }
        }

        void stop() throws InterruptedException {
            stopped = true;
            for (var thread : threads) thread.join();
        }
    }

    private static void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Takes a moment before and after it counts, so that a kill hits both. */
    private HttpServer bank() throws IOException {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Thread::startVirtualThread);
        server.createContext("/pay", exchange -> {
            pause(ThreadLocalRandom.current().nextInt(150));
            int id = Integer.parseInt(exchange.getRequestURI().getQuery());
            payments.computeIfAbsent(id, _ -> new AtomicInteger()).incrementAndGet();
            pause(ThreadLocalRandom.current().nextInt(150));
            answer(exchange, "receipt " + id);
        });
        server.createContext("/mail", exchange -> {
            var mail = exchange.getRequestURI().getQuery().split("=");
            mailKeys.computeIfAbsent(Integer.valueOf(mail[0]), _ -> ConcurrentHashMap.newKeySet()).add(mail[1]);
            answer(exchange, "");
        });
        server.start();
        return server;
    }

    private static void answer(HttpExchange exchange, String text) throws IOException {
        try (exchange) {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(text.getBytes());
        }
    }

    private static Running start(String database, String bank, Connection db) throws IOException {
        boolean isFirst = strings(db, "select 1 where to_regclass('blade_server') is not null").isEmpty();
        var before = isFirst ? List.of() : strings(db, "select id from blade_server");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"), KillTest.class.getName(), database, bank)
                .redirectError(ProcessBuilder.Redirect.appendTo(new File("target/kill-test.log"))).start();
        var reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
        var line = reader.readLine();
        Thread.ofVirtual().start(() -> {
            try {
                while (reader.readLine() != null) {}
            } catch (IOException ignored) {}
        });
        assertTrue(line != null, "The server did not start, see target/kill-test.log");
        var id = strings(db, "select id from blade_server").stream().filter(one -> !before.contains(one)).toList().getFirst();
        return new Running(process, new Client(Integer.parseInt(line.split(" ")[0]), line.split(" ")[1]), id);
    }

    private static Duration since(long nanos) {
        return Duration.ofNanos(System.nanoTime() - nanos);
    }

    private static List<String> strings(Connection db, String sql) {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            var list = new ArrayList<String>();
            while (rows.next()) list.add(rows.getString(1));
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException(sql, e);
        }
    }
}
