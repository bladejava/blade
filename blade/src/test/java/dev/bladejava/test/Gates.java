package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import java.lang.management.ManagementFactory;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.LongAdder;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;

/**
 * The numbers of the contract that a busy machine cannot decide as a test: memory of sleeping jobs, and speed next to
 * plain JDBC. Run it with DATABASE_URL set and, for a steady heap, -Xmx256m.
 */
final class Gates {
    private static final String TABLE = "create table note(id bigint generated always as identity primary key, text text not null)";
    private static final String INSERT = "insert into note(text) values(?)";
    private static final int SLEEPING = 100_000;

    static final class App {
        @Write(EVERYONE)
        void add(String text) {
            Db.run(INSERT, text);
        }

        @Write(ADMIN)
        void nap(Job job) {
            job.sleep(Duration.ofDays(30));
        }
    }

    private Gates() {}

    public static void main(String... arguments) throws Exception {
        var database = Server.make(TABLE);
        try (var blade = database.run(new App()); var db = connect(database)) {
            sleepingJobs(blade.port(), Server.admin(blade.port()).orElseThrow(), db);
            for (int clients : new int[] {1, 8, 16}) speed(clients, blade.port(), database);
        } finally {
            database.drop();
        }
    }

    // ---- Memory

    /** They are started over HTTP like any other, so whatever a job leaves behind in the server is counted. */
    private static void sleepingJobs(int port, String token, Connection db) throws Exception {
        start(port, token, 0, 2000); // classes and caches
        long before = used();
        long begin = System.nanoTime();
        start(port, token, 2000, 2000 + SLEEPING);
        long after = used();
        try (var rows = db.createStatement().executeQuery("select count(*) from blade_job where state = 'SLEEPING'")) {
            rows.next();
            System.out.printf("%d jobs sleep. Memory %.1f MB before, %.1f MB after %d more, started in %d s%n",
                    rows.getInt(1), before / 1e6, after / 1e6, SLEEPING, (System.nanoTime() - begin) / 1_000_000_000);
        }
    }

    private static void start(int port, String token, int from, int to) throws Exception {
        var threads = new ArrayList<Thread>();
        for (int i = 0; i < 32; i++) {
            int first = from + i;
            threads.add(Thread.ofPlatform().start(() -> {
                try (var client = new Wire(port)) {
                    for (int key = first; key < to; key += 32) client.post("/api/app/nap", "{}", "Authorization: Bearer " + token + "\r\nIdempotency-Key: " + key + "\r\n", 202);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        for (var thread : threads) thread.join();
    }

    private static long used() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(500);
        }
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    // ---- Speed

    private static void speed(int clients, int port, Server database) throws Exception {
        var ratios = new ArrayList<Double>();
        double jdbc = 0;
        double http = 0;
        for (int round = 0; round < 6; round++) { // turn by turn, because other programs use this machine too
            jdbc = perSecond(clients, () -> new Plain(connect(database)));
            http = perSecond(clients, () -> new Http(new Wire(port)));
            if (round > 0) ratios.add(http / jdbc);
        }
        ratios.sort(null);
        System.out.printf("%2d clients: %.0f writes/s with JDBC, %.0f over HTTP in the last round; HTTP/JDBC in the middle %.0f%%, from %.0f%% to %.0f%%%n",
                clients, jdbc, http, 100 * ratios.get(ratios.size() / 2), 100 * ratios.getFirst(), 100 * ratios.getLast());
    }

    private interface Writer extends AutoCloseable {
        void write() throws Exception;
    }

    /** The same transaction, as a careful program would write it. */
    private record Plain(Connection connection) implements Writer {
        Plain {
            try {
                connection.setAutoCommit(false);
                connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void write() throws Exception {
            try (var statement = connection.prepareStatement(INSERT)) {
                statement.setString(1, "hello");
                statement.executeUpdate();
            }
            connection.commit();
        }

        @Override
        public void close() throws Exception {
            connection.close();
        }
    }

    private record Http(Wire wire) implements Writer {
        @Override
        public void write() throws Exception {
            wire.post("/api/app/add", "{\"text\":\"hello\"}", "", 204);
        }

        @Override
        public void close() throws Exception {
            wire.close();
        }
    }

    private static double perSecond(int clients, Callable<Writer> open) throws Exception {
        var done = new LongAdder();
        long end = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        var threads = new ArrayList<Thread>();
        for (int i = 0; i < clients; i++) {
            threads.add(Thread.ofPlatform().start(() -> {
                try (var writer = open.call()) {
                    while (System.nanoTime() < end) {
                        writer.write();
                        done.increment();
                    }
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        for (var thread : threads) thread.join();
        return done.sum() / 3.0;
    }

    private static Connection connect(Server database) throws Exception {
        return DriverManager.getConnection(database.jdbc());
    }

    /** One connection that stays open. Java's HttpClient would use more of the machine than the server. */
    private static final class Wire implements AutoCloseable {
        private final Socket socket;
        private final int port;
        private final byte[] buffer = new byte[4096];

        Wire(int port) throws Exception {
            this.port = port;
            socket = new Socket("127.0.0.1", port);
            socket.setTcpNoDelay(true);
        }

        void post(String path, String json, String headers, int status) throws Exception {
            socket.getOutputStream().write(("POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nContent-Type: application/json\r\n" + headers
                    + "Content-Length: " + json.length() + "\r\n\r\n" + json).getBytes(StandardCharsets.US_ASCII));
            var answer = new StringBuilder();
            while (!isWhole(answer)) {
                int read = socket.getInputStream().read(buffer);
                if (read < 0) throw new IllegalStateException("Closed after: " + answer);
                answer.append(new String(buffer, 0, read, StandardCharsets.US_ASCII));
            }
            if (!answer.toString().startsWith("HTTP/1.1 " + status)) throw new IllegalStateException(answer.toString());
        }

        private static boolean isWhole(StringBuilder answer) {
            int body = answer.indexOf("\r\n\r\n") + 4;
            if (body < 4) return false;
            var length = answer.substring(0, body).toLowerCase(Locale.ROOT).split("content-length: ");
            return length.length == 1 || answer.length() - body >= Integer.parseInt(length[1].split("\r\n")[0]);
        }

        @Override
        public void close() throws Exception {
            socket.close();
        }
    }
}
