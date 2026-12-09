package dev.bladejava.test;

import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Db;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static dev.bladejava.Who.ANY_USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code java -cp ... blade.Blade} as blade run, blade check and a container start it: a process that reads its environment. */
class MainTest {
    static class Good {
        @Read(ANY_USER)
        String whoAmI(User me) { return me.name(); }
    }

    static class Wrong {
        @Read(ANY_USER)
        List<String> lost(User me) { return Db.list(String.class, "select title from lost where owner = ?", me.id()); }
    }

    @TempDir
    Path dir;
    private final Server database = Server.make();
    private final List<Process> started = new ArrayList<>();
    private Map<String, String> changes = Map.of();

    @AfterEach
    void drop() throws InterruptedException {
        for (var process : started) process.destroyForcibly().waitFor();
        database.drop();
    }

    @Test
    void theAgentOnThisComputerIsTheFirstAdmin() throws Exception {
        var blade = start(Good.class, Map.of("PORT", "0", "BLADE_DATA", "my-data"), List.of());
        int port = port(blade);
        var secret = Files.readString(dir.resolve("my-data/mcp-secret")).strip();
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("my-data/mcp-secret"))));
        assertTrue(mcp(port, secret, "").body().contains("sign up"), "nobody is there yet: " + mcp(port, secret, "").body());

        var nobody = new Client(port, "");
        for (var name : List.of("Ann", "Bob")) {
            assertEquals(200, nobody.post("/api/blade/signup", "{\"name\":\"" + name + "\",\"email\":\"" + name + "@ex.com\",\"password\":\"correct-horse-1\"}").status());
        }
        assertTrue(mcp(port, secret, "").body().contains("\"text\":\"Ann\""), mcp(port, secret, "").body());
        assertEquals(401, mcp(port, "wrong", "").status());
        assertEquals(403, mcp(port, secret, "https://evil.example").status());
        assertEquals(401, Client.send(nobody.request("/api/good/whoAmI").header("X-Blade-Mcp-Secret", secret).GET()).status(), "for /mcp alone");
        assertEquals("{\"user\":null}", Client.send(nobody.request("/api/blade/me").header("X-Blade-Mcp-Secret", secret).GET()).body());
    }

    @Test
    void onlineThereIsNoSecretForAnAgent() throws Exception {
        var blade = start(Good.class, Map.of("PORT", "0", "BLADE_URL", "http://localhost", "BLADE_SECRET", "a-secret-of-at-least-32-characters!"), List.of());
        int port = port(blade);
        assertFalse(Files.exists(dir.resolve("data/mcp-secret")));
        assertEquals(401, mcp(port, "", "").status());
    }

    @Test
    void inAContainerWithoutBladeUrlItSaysWhatToSet() throws Exception {
        var container = Map.of("PORT", "0", "KUBERNETES_SERVICE_HOST", "10.0.0.1");
        var blade = start(Good.class, container, List.of());
        assertTrue(blade.waitFor(20, TimeUnit.SECONDS), log());
        assertEquals(1, blade.exitValue(), log());
        assertTrue(log().contains("BLADE_URL is not set") && log().contains("https://") && !log().contains("\tat "), log());

        var dev = start(Good.class, container, List.of("-Dblade.dev=true")); // blade run in a dev container
        port(dev);
    }

    @Test
    void checkStartsItOnAnEmptyDatabaseAndLeavesNothing() throws Exception {
        var good = start(Good.class, Map.of(), List.of(), "--check");
        assertTrue(good.waitFor(30, TimeUnit.SECONDS), log());
        assertEquals(0, good.exitValue(), log());
        assertFalse(Files.exists(dir.resolve("data")), "a check is no run");

        var wrong = start(Wrong.class, Map.of(), List.of(), "--check");
        assertTrue(wrong.waitFor(30, TimeUnit.SECONDS), log());
        assertEquals(1, wrong.exitValue(), log());
        assertTrue(log().contains("relation \"lost\" does not exist") && !log().contains("\tat "), log());
    }

    /** Let through in a release once, it never needs BLADE_FORCE_DB again: a check starts on a new database, where nothing runs. */
    @Test
    void checkTakesWhatOnlyARunningVersionWouldRefuse() throws Exception {
        changes = Map.of("001.sql", "create table note(text text)", "002.sql", "alter table note add price int not null");
        var check = start(Good.class, Map.of(), List.of(), "--check");
        assertTrue(check.waitFor(30, TimeUnit.SECONDS), log());
        assertEquals(0, check.exitValue(), log());
    }

    private static Client.Reply mcp(int port, String secret, String origin) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp")).header("Content-Type", "application/json")
                .header("X-Blade-Mcp-Secret", secret)
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"good_whoAmI\"}}"));
        return Client.send(origin.isEmpty() ? request : request.header("Origin", origin));
    }

    /** With a class path that has this class and no other of the tests. */
    private Process start(Class<?> program, Map<String, String> environment, List<String> options, String... arguments) throws Exception {
        var tests = Path.of(program.getProtectionDomain().getCodeSource().getLocation().toURI());
        var classes = Files.createTempDirectory(dir, "classes");
        var file = program.getName().replace('.', '/') + ".class";
        Files.createDirectories(classes.resolve(file).getParent());
        Files.copy(tests.resolve(file), classes.resolve(file));
        Files.createDirectories(classes.resolve("db"));
        for (var change : changes.entrySet()) Files.writeString(classes.resolve("db").resolve(change.getKey()), change.getValue());
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(options);
        command.addAll(List.of("-cp", classes + File.pathSeparator + System.getProperty("java.class.path").replace(tests.toString(), ""), "dev.bladejava.Blade"));
        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("log").toFile());
        builder.environment().keySet().removeIf(name -> name.startsWith("BLADE_"));
        builder.environment().put("DATABASE_URL", database.url());
        builder.environment().putAll(environment);
        started.add(builder.start());
        return started.getLast();
    }

    private String log() throws IOException {
        return Files.readString(dir.resolve("log"));
    }

    private int port(Process blade) throws Exception {
        for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); System.nanoTime() < end; Thread.sleep(20)) {
            var line = log().lines().filter(text -> text.startsWith("http://127.0.0.1:")).findFirst();
            if (line.isPresent()) return Integer.parseInt(line.get().replaceFirst(".*:", ""));
            assertTrue(blade.isAlive(), log());
        }
        throw new AssertionError(log());
    }
}
