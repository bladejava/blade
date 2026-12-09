package dev.bladejava.internal.boot;

import dev.bladejava.Blade;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Scratch;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.Program;
import dev.bladejava.internal.run.BladeApp;
import dev.bladejava.internal.run.Jobs;
import dev.bladejava.internal.run.Totp;
import dev.bladejava.internal.spi.Access;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Starts given objects instead of the program on the class path, which is how Blade.run finds one. */
public final class Server {
    /** A failing retry is tried again after a moment, not after minutes. */
    private static final List<Duration> PAUSES = Collections.nCopies(4, Duration.ofMillis(20));

    private final Scratch scratch;
    private final TreeMap<String, String> changes = new TreeMap<>();
    private Optional<URI> alerts = Optional.empty();
    private Optional<String> force = Optional.empty();
    private boolean online;
    private Optional<String> secret = Optional.empty();
    private Map<String, String> env = Map.of();
    private Path dataDir = Path.of("target/test-data");
    private int proxies = 0;
    private boolean autoAdmin = true;
    private Duration slowSql = Duration.ofMillis(500);
    private Optional<URI> otlp = Optional.empty();

    private Server(Scratch scratch) {
        this.scratch = scratch;
    }

    /** With a new database, which stays until drop. */
    public static Server make(String... changes) {
        return new Server(Scratch.make(System.getenv("DATABASE_URL"))).changes(changes);
    }

    /** Another server on a database that is there. */
    public static Server on(String url) {
        return new Server(new Scratch(url, url.replaceFirst("\\?.*", "").replaceFirst(".*/", "")));
    }

    private static final Map<Integer, String> ADMINS = new ConcurrentHashMap<>();

    /** The token of the first admin of the server at this port, or empty when it was started in another way. */
    public static Optional<String> admin(int port) {
        return Optional.ofNullable(ADMINS.get(port));
    }

    /** One server that takes its database with it. */
    public static Blade start(Object... objects) {
        return make().startAndDrop(objects);
    }

    /** The files 001.sql, 002.sql and so on. */
    public Server changes(String... sql) {
        changes.clear();
        for (int i = 0; i < sql.length; i++) changes.put("%03d.sql".formatted(i + 1), sql[i]);
        return this;
    }

    /** As BLADE_FORCE_DB. */
    public Server force(String file) {
        force = Optional.of(file);
        return this;
    }

    public Server alerts(URI url) {
        alerts = Optional.of(url);
        return this;
    }

    public Server online() {
        online = true;
        if (secret.isEmpty()) secret = Optional.of("online-test-blade-secret-at-least-32-chars-long!");
        return this;
    }

    public Server onlineWithRawSecret(String rawSecret) {
        online = true;
        secret = Optional.ofNullable(rawSecret);
        return this;
    }

    public Server secret(String rawSecret) {
        secret = Optional.ofNullable(rawSecret);
        return this;
    }

    public Server env(Map<String, String> overrides) {
        env = Map.copyOf(overrides);
        return this;
    }

    public Server dataDir(Path dir) {
        dataDir = dir;
        return this;
    }

    public Server proxies(int count) {
        proxies = count;
        return this;
    }

    public Server withoutAutoAdmin() {
        autoAdmin = false;
        return this;
    }

    public Server slowSql(Duration threshold) {
        slowSql = threshold;
        return this;
    }

    public Server otlp(URI endpoint) {
        otlp = Optional.of(endpoint);
        return this;
    }

    public static Optional<String> firstAdminToken(Blade blade) {
        return ((BladeRuntime) Access.get().unwrapBlade(blade)).firstAdminToken();
    }

    public static String totpCodeAt(String base32Secret, java.time.Instant time) {
        return Totp.codeAt(base32Secret, time);
    }

    public static void ensureLocalSecret(Path dataDir) {
        Crypto.configure(Optional.empty(), false, false, dataDir);
    }

    public static void client(java.nio.file.Path out, Object... objects) throws java.io.IOException {
        BladeRuntime.writeClient(Program.of(List.of(objects), new TreeMap<>(), Set.of()), out);
    }

    public Blade run(Object... objects) {
        return blade(() -> {}, objects);
    }

    public Blade startAndDrop(Object... objects) {
        try {
            return blade(scratch::drop, objects);
        } catch (RuntimeException e) {
            scratch.drop();
            throw e;
        }
    }

    private Blade blade(Runnable afterClose, Object... objects) {
        var portRef = new java.util.concurrent.atomic.AtomicInteger();
        var runtime = new BladeRuntime(
                Program.of(List.of(objects), changes, Set.of()),
                new BladeApp.Config(scratch.url(), 0, PAUSES, alerts, true, force, online, secret, env, dataDir, proxies, Optional.empty(), slowSql, otlp),
                () -> {
                    int bound = portRef.get();
                    if (bound > 0) ADMINS.remove(bound);
                    afterClose.run();
                });
        int port = runtime.port();
        portRef.set(port);
        if (autoAdmin) ADMINS.put(port, runtime.signIn("Admin"));
        else ADMINS.remove(port);
        return (Blade) Access.get().wrapBlade(runtime);
    }

    public String url() {
        return scratch.url();
    }

    /** For a test that looks into the database itself. */
    public String jdbc() {
        return Database.jdbc(url());
    }

    public void sql(String sql) {
        Scratch.execute(url(), sql);
    }

    public void drop() {
        scratch.drop();
    }
}
