package dev.bladejava.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Uses the command as people do: the finished jar, in a process of its own, in a Maven project with no mvnw. The
 * program does not use Blade: it talks to DATABASE_URL with pgjdbc, which its pom names, and listens on PORT.
 */
class CommandTest {
    /** Kept between tests, so that Postgres and Maven are downloaded once for each clean build. */
    private static final Path HOME = Path.of("target", "test-home").toAbsolutePath();

    private static final String POM = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <groupId>test</groupId>
                <artifactId>shop</artifactId>
                <version>1</version>
                <properties>
                    <maven.compiler.release>27</maven.compiler.release>
                    <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                </properties>
                <dependencies>
                    <dependency>
                        <groupId>org.postgresql</groupId>
                        <artifactId>postgresql</artifactId>
                        <version>42.7.15</version>
                    </dependency>
                    <!-- more -->
                </dependencies>
            </project>
            """;

    /** Opens PORT, says what it sees, then beats while alive. Takes a moment to stop, as a program finishing a write does. */
    private static final String MAIN = """
            package shop;

            import com.sun.net.httpserver.HttpServer;
            import java.net.InetSocketAddress;
            import java.nio.file.Files;
            import java.nio.file.Path;
            import shop.store.Store;

            public class Main {
                public static void main(String[] args) throws Exception {
                    String version;
                    try (var in = Main.class.getResourceAsStream("/version.txt")) {
                        version = new String(in.readAllBytes()).strip();
                    }
                    int port = Integer.parseInt(System.getenv("PORT"));
                    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
                    server.createContext("/", exchange -> {
                        var body = version.getBytes();
                        exchange.sendResponseHeaders(200, body.length);
                        try (var out = exchange.getResponseBody()) {
                            out.write(body);
                        }
                    });
                    server.start();
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                        try {
                            Thread.sleep(1000);
                        } catch (InterruptedException e) {
                            return;
                        }
                        server.stop(0);
                        System.out.println("stopped " + version);
                    }));
                    System.out.println("version=" + version + " visit=" + Store.visit() + " port=" + port);
                    System.out.println("server=" + Store.one("select concat_ws(',', current_setting('server_version_num'), "
                            + "current_setting('fsync'), current_setting('listen_addresses'), "
                            + "current_setting('server_encoding'), datcollate) from pg_database where datname = current_database()"));
                    while (true) {
                        // Later is not loaded until it is asked for, which may be after the next compile began.
                        Files.writeString(Path.of("heartbeat"), Files.exists(Path.of("ask")) ? shop.store.Later.say(version) : version);
                        Thread.sleep(50);
                    }
                }
            }
            """;

    private static final String STORE = """
            package shop.store;

            import java.sql.DriverManager;
            import java.sql.SQLException;

            public final class Store {
                public static String visit() throws SQLException {
                    one("create table if not exists visit(id int generated always as identity)");
                    return one("insert into visit default values returning id");
                }

                public static String one(String sql) throws SQLException {
                    try (var connection = DriverManager.getConnection(System.getenv("DATABASE_URL"));
                            var statement = connection.createStatement()) {
                        if (!statement.execute(sql)) return "";
                        var rows = statement.getResultSet();
                        rows.next();
                        return rows.getString(1);
                    }
                }
            }
            """;

    @TempDir
    Path dir;
    private Path project;
    private Path main;
    private Path log;
    private Process running;

    @BeforeEach
    void makeProject() throws IOException {
        log = dir.resolve("log.txt");
        project = dir.resolve("shop");
        main = project.resolve("src/main/java/shop/Main.java");
        write(project.resolve("pom.xml"), POM);
        write(main, MAIN);
        write(project.resolve("src/main/java/shop/store/Store.java"), STORE);
        write(project.resolve("src/main/resources/version.txt"), "one");
        write(project.resolve("src/main/java/shop/store/Later.java"),
                "package shop.store; public class Later { public static String say(String version) { return \"later \" + version; } }");
    }

    @AfterEach
    void stop() throws Exception {
        if (running == null) return;
        running.destroy();
        assertTrue(running.waitFor(40, TimeUnit.SECONDS), "it did not stop");
        running = null;
    }

    @Test
    void runRestartsTheProgramAndNotTheDatabase() throws Exception {
        int chosen = freePort();
        var builder = blade();
        builder.environment().put("PORT", String.valueOf(chosen));
        running = builder.start();
        waitForLog("version=one visit=1 port=" + chosen);
        waitForLog("server=160016,on,127.0.0.1,UTF8,C");
        assertEquals("one", get(chosen));
        var server = serverPid();
        assertOwnerOnly(project.resolve("data/postgres"));
        assertOwnerOnly(project.resolve("data/postgres/password"));
        var second = blade();
        second.environment().put("PORT", String.valueOf(freePort()));
        assertEquals(1, second.start().waitFor());
        assertTrue(read(log).contains("Another blade run is using"), read(log));

        write(project.resolve("src/main/resources/version.txt"), "two");
        waitForLog("version=two visit=2 port=" + chosen);
        assertEquals("two", get(chosen));
        assertTrue(read(log).contains("stopped one"), "the old program is asked to stop, and given the time it takes");
        assertEquals(server, serverPid());

        // The program survives a compile error, although Maven has emptied target/classes.
        write(main, MAIN + "broken");
        waitForLog("The last working version is still running");
        write(project.resolve("ask"), "");
        await("a class that was not loaded yet", () -> read(project.resolve("heartbeat")).equals("later two"));

        // A version that compiles but fails before opening its port rolls back to the last working version.
        write(main, """
                package shop;
                public class Main {
                    public static void main(String[] args) {
                        System.err.println("startup-boom");
                        System.exit(42);
                    }
                }
                """);
        waitForLog("This version did not start. The last working version starts again.");
        waitForLog("version=two visit=3 port=" + chosen);
        assertEquals("two", get(chosen));

        // A new library in the pom is there for the next compile.
        write(project.resolve("pom.xml"), POM.replace("<!-- more -->",
                "<dependency><groupId>org.tukaani</groupId><artifactId>xz</artifactId><version>1.12</version></dependency>"));
        write(main, MAIN.replace("\"version=\"", "org.tukaani.xz.XZ.class.getSimpleName() + \" version=\""));
        waitForLog("XZ version=two visit=4 port=" + chosen);

        stop();
        assertFalse(alive(server), "no server may be left behind");
        assertFalse(Files.exists(project.resolve("data/postgres/cluster/postmaster.pid")));
    }

    @Test
    void portDefaultsAndMovesToNextFreeWhenTaken() throws Exception {
        write(main, """
                package shop;
                public class Main {
                    public static void main(String[] args) { System.out.println("port=" + System.getenv("PORT")); }
                }
                """);

        // Invalid PORT gets a clear error naming the default.
        for (var bad : List.of("0", "abc", "70000")) {
            Files.deleteIfExists(log);
            var builder = blade();
            builder.environment().put("DATABASE_URL", "postgres://elsewhere/shop");
            builder.environment().put("PORT", bad);
            assertEquals(1, builder.start().waitFor());
            assertTrue(read(log).contains("PORT is '" + bad + "'") && read(log).contains("9000"), read(log));
        }

        // Busy PORT moves to the next free port.
        try (var busy = new ServerSocket(0, 1, InetAddress.ofLiteral("127.0.0.1"))) {
            int taken = busy.getLocalPort();
            Files.deleteIfExists(log);
            var builder = blade();
            builder.environment().put("DATABASE_URL", "postgres://elsewhere/shop");
            builder.environment().put("PORT", String.valueOf(taken));
            running = builder.start();
            waitForLog("Port " + taken + " is taken, so the program gets ");
            var matcher = Pattern.compile("Port " + taken + " is taken, so the program gets (\\d+)\\.").matcher(read(log));
            assertTrue(matcher.find(), read(log));
            var assigned = matcher.group(1);
            assertTrue(Integer.parseInt(assigned) > taken);
            waitForLog("port=" + assigned);
            stop();
        }

        // Default PORT is 9000 (or the next free one if 9000 is busy on the host).
        Files.deleteIfExists(log);
        var builder = blade();
        builder.environment().put("DATABASE_URL", "postgres://elsewhere/shop");
        builder.environment().remove("PORT");
        running = builder.start();
        waitForLog("port=");
        var assigned = Integer.parseInt(Pattern.compile("port=(\\d+)").matcher(read(log)).results()
                .findFirst().orElseThrow().group(1));
        assertTrue(assigned >= Runner.DEFAULT_PORT && assigned <= Runner.DEFAULT_PORT + 100, read(log));
    }

    @Test
    void aKilledRunIsCleanedUpByTheNext() throws Exception {
        int port = freePort();
        var first = blade();
        first.environment().put("PORT", String.valueOf(port));
        running = first.start();
        waitForLog("version=one visit=1");
        var left = serverPid();
        running.destroyForcibly().waitFor();
        assertTrue(alive(left), "kill -9 cannot stop the server");

        var second = blade();
        second.environment().put("PORT", String.valueOf(port));
        running = second.start();
        waitForLog("version=one visit=2");
        assertFalse(alive(left));
        stop();

        // The number in an old file may now be another program's, which must be left alone.
        var other = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "jshell").toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            write(project.resolve("data/postgres/cluster/postmaster.pid"),
                    other.pid() + "\n.\n" + Instant.now().minusSeconds(3600).getEpochSecond() + "\n");
            var third = blade();
            third.environment().put("PORT", String.valueOf(port));
            running = third.start();
            waitForLog("version=one visit=3");
            assertTrue(other.isAlive());
        } finally {
            other.destroy();
        }
    }

    @Test
    void aDatabaseUrlThatIsGivenIsUsedAsItIs() throws Exception {
        write(main, """
                package shop;
                public class Main {
                    public static void main(String[] args) { System.out.println("url=" + System.getenv("DATABASE_URL")); }
                }
                """);
        var builder = blade();
        builder.environment().put("DATABASE_URL", "postgres://elsewhere/shop");
        builder.environment().put("PORT", String.valueOf(freePort()));
        running = builder.start();
        waitForLog("url=postgres://elsewhere/shop");
        assertFalse(Files.exists(project.resolve("data")));
    }

    @Test
    void aMirrorAndNoProxyAreRespectedAndSha256IsChecked() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var asked = new ArrayList<String>();
        server.createContext("/", exchange -> {
            asked.add(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) {
                out.write("not what was published".getBytes());
            }
        });
        server.start();
        try {
            // Even with a dead HTTP_PROXY, NO_PROXY=127.0.0.1 reaches the local mirror directly.
            var home = dir.resolve("home");
            var builder = blade("-Duser.home=" + home);
            builder.environment().put("PORT", String.valueOf(freePort()));
            builder.environment().put("BLADE_MIRROR", "http://127.0.0.1:" + server.getAddress().getPort() + "/maven2/");
            builder.environment().put("HTTP_PROXY", "http://127.0.0.1:1");
            builder.environment().put("http_proxy", "http://127.0.0.1:1");
            builder.environment().put("NO_PROXY", "127.0.0.1");
            builder.environment().put("no_proxy", "127.0.0.1");
            assertEquals(1, builder.start().waitFor());
            assertTrue(read(log).contains("does not match its SHA-256"), read(log));
            assertTrue(asked.getFirst().startsWith("/maven2/io/zonky/test/postgres/embedded-postgres-binaries-"), asked::toString);
            try (var left = Files.list(home.resolve(".blade/postgres"))) {
                assertEquals(List.of(), left.toList(), "nothing was installed");
            }

            // Without NO_PROXY, the dead HTTP_PROXY fails and names HTTP_PROXY and NO_PROXY.
            Files.deleteIfExists(log);
            var blocked = blade("-Duser.home=" + dir.resolve("home-blocked"));
            blocked.environment().put("PORT", String.valueOf(freePort()));
            blocked.environment().put("BLADE_MIRROR", "http://127.0.0.1:" + server.getAddress().getPort() + "/maven2/");
            blocked.environment().put("HTTP_PROXY", "http://127.0.0.1:1");
            blocked.environment().put("http_proxy", "http://127.0.0.1:1");
            blocked.environment().remove("NO_PROXY");
            blocked.environment().remove("no_proxy");
            assertEquals(1, blocked.start().waitFor());
            var blockedLog = read(log);
            assertTrue(blockedLog.contains("HTTP_PROXY") && blockedLog.contains("NO_PROXY"), blockedLog);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void scriptsCarryTemurin27AndVerifySha256() throws Exception {
        var outDir = dir.resolve("scripts");
        Files.createDirectories(outDir);
        var writeScripts = new ProcessBuilder(java(), "-cp", jar(), "dev.bladejava.cli.Scripts", outDir.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        assertEquals(0, writeScripts.waitFor(), () -> read(log));

        var sh = outDir.resolve("blade");
        var cmd = outDir.resolve("blade.cmd");
        assertTrue(Files.exists(sh) && Files.exists(cmd));
        var jarSha = Download.sha256(Path.of(jar()));
        var shText = read(sh);
        var cmdText = read(cmd);

        for (var text : List.of(shText, cmdText)) {
            assertFalse(text.contains("@BLADE_VERSION@") || text.contains("@BLADE_SHA256@"), text);
            assertTrue(text.contains("3.0.0-alpha.2"), text);
            assertTrue(text.contains(jarSha), text);
            assertTrue(text.contains("27.0.1.1+4"), text);
            assertTrue(text.contains("adoptium/temurin27-binaries/releases/download/jdk-27.0.1.1"), text);
            assertTrue(text.contains("JAVA_TOOL_OPTIONS") && text.contains("_JAVA_OPTIONS")
                    && text.contains("JDK_JAVA_OPTIONS") && text.contains("CLASSPATH"), text);
        }
        assertTrue(shText.contains("OpenJDK27U-jdk_x64_linux_hotspot_27.0.1.1_4.tar.gz"));
        assertTrue(shText.contains("005e57ee860978acfeeff1be2b30f770664fe2b941e9b803c61c76992086d107"));
        assertTrue(shText.contains("OpenJDK27U-jdk_aarch64_linux_hotspot_27.0.1.1_4.tar.gz"));
        assertTrue(shText.contains("fc6986815165fc9506eb6a01ace00942f5c91c993102355ab01cea3e2de9736d"));
        assertTrue(shText.contains("OpenJDK27U-jdk_aarch64_mac_hotspot_27.0.1.1_4.tar.gz"));
        assertTrue(shText.contains("bd5ff11de5e247372e8b27df700938bd02fe8fe81e24cd297e1daeb027d3151b"));
        assertTrue(cmdText.contains("OpenJDK27U-jdk_x64_windows_hotspot_27.0.1.1_4.zip"));
        assertTrue(cmdText.contains("e3e9ac4d0f9213ae8b79021063bcfe3111aabf42b94b9a28e836fe75e719fd87"));
        assertEquals(1, Pattern.compile("(?m)^:fetch_check\\r?$").matcher(cmdText).results().count(),
                "blade.cmd must define :fetch_check exactly once:\n" + cmdText);
        assertEquals(1, Pattern.compile("(?m)^:fetch_http\\r?$").matcher(cmdText).results().count(),
                "blade.cmd must define :fetch_http exactly once:\n" + cmdText);

        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertTrue(Files.isExecutable(sh));
            assertEquals(0, new ProcessBuilder("sh", "-n", sh.toString()).start().waitFor());

            // A corrupted blade-cli.jar in BLADE_DOWNLOAD is rejected before anything is installed.
            var badDownload = dir.resolve("bad-download");
            var fakeHome = dir.resolve("fake-home");
            write(badDownload.resolve("blade-cli.jar"), "corrupted");
            Files.deleteIfExists(log);
            var run = new ProcessBuilder(sh.toString(), "run").redirectErrorStream(true)
                    .redirectOutput(log.toFile());
            run.environment().put("HOME", fakeHome.toString());
            run.environment().put("BLADE_DOWNLOAD", badDownload.toString());
            assertEquals(1, run.start().waitFor());
            assertTrue(read(log).contains("does not match its SHA-256"), read(log));
            assertFalse(Files.exists(fakeHome.resolve(".blade/blade/3.0.0-alpha.2/blade-cli.jar")));
        }
    }

    @Test
    void mistakesGetOneClearMessage() throws Exception {
        assertFails(dir, "There is no pom.xml here", "run");
        assertFails(dir, "blade run", "help");

        var builder = blade("-Dos.arch=riscv64");
        builder.environment().put("PORT", String.valueOf(freePort()));
        assertEquals(1, builder.start().waitFor());
        assertTrue(read(log).contains("riscv64") && read(log).contains("Set DATABASE_URL"), read(log));

        write(project.resolve("src/main/java/shop/Other.java"),
                "package shop; public class Other { public static void main(String[] args) {} }");
        var multi = blade();
        multi.environment().put("PORT", String.valueOf(freePort()));
        running = multi.start();
        waitForLog("needs one class with a main method that calls Blade.run. Found: [shop.");
    }

    private void assertFails(Path in, String message, String command) throws Exception {
        Files.deleteIfExists(log);
        assertEquals(1, blade().directory(in.toFile()).command(java(), "-jar", jar(), command).start().waitFor());
        var text = read(log);
        assertTrue(text.contains(message) && !text.contains("\tat "), text);
    }

    /** blade run in the project, with no database of the machine's. */
    private ProcessBuilder blade(String... options) {
        var command = new ArrayList<>(List.of(java(), "-Duser.home=" + HOME));
        command.addAll(List.of(options)); // a later -D wins
        command.addAll(List.of("-jar", jar(), "run"));
        var builder = new ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        builder.environment().remove("DATABASE_URL");
        builder.environment().remove("BLADE_DATA");
        builder.environment().remove("PORT");
        return builder;
    }

    private static int freePort() throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.ofLiteral("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    private static String get(int port) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).build(),
                    BodyHandlers.ofString()).body();
        }
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static String jar() {
        return Path.of("target", "blade-cli.jar").toAbsolutePath().toString();
    }

    /** Long enough for the first download of Postgres and of what Maven needs. */
    private void await(String what, BooleanSupplier done) throws InterruptedException {
        var end = Instant.now().plus(Duration.ofMinutes(8));
        while (!done.getAsBoolean()) {
            assertTrue(Instant.now().isBefore(end) && (running.isAlive() || done.getAsBoolean()),
                    () -> "Waited in vain for " + what + ". Log:\n" + read(log));
            Thread.sleep(100);
        }
    }

    private void waitForLog(String text) throws InterruptedException {
        await(text, () -> read(log).contains(text));
    }

    private long serverPid() {
        return Long.parseLong(read(project.resolve("data/postgres/cluster/postmaster.pid")).lines().findFirst().orElseThrow());
    }

    private static boolean alive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static void assertOwnerOnly(Path path) throws IOException {
        if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            var permissions = PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
            assertTrue(permissions.endsWith("------"), path + " " + permissions);
        } else {
            var entries = Files.getFileAttributeView(path, AclFileAttributeView.class).getAcl();
            assertEquals(1, entries.stream().map(AclEntry::principal).distinct().count(), entries::toString);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            return e.toString();
        }
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
