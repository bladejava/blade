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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests new, check, db, build, and docs through the finished blade-cli.jar.
 */
class CliCommandsTest {
    private static final Path HOME = Path.of("target", "test-home").toAbsolutePath();

    @TempDir
    Path dir;

    private record Result(int code, String output) {}

    @Test
    void versionAndHelpFlagsExitZero() throws Exception {
        for (var flag : List.of("--version", "-v")) {
            var res = run(dir, flag);
            assertEquals(0, res.code, flag + ": " + res.output);
            assertTrue(res.output.contains("3.0.0-alpha.3"), flag + ": " + res.output);
        }
        for (var flag : List.of("--help", "-h")) {
            var res = run(dir, flag);
            assertEquals(0, res.code, flag + ": " + res.output);
            assertTrue(res.output.contains("blade new") && res.output.contains("blade check"), flag + ": " + res.output);
        }
    }

    @Test
    void buildWithBladeRuntimeDependenciesAvoidsJavaSeAndJavaDesktop() throws Exception {
        var project = bladeApp("jdepsapp");
        write(project.resolve("src/main/java/jdepsapp/Main.java"), """
                package jdepsapp;
                public class Main {
                    public static void main(String[] args) {
                        System.exit(1); // skip AOT training quickly
                    }
                }
                """);
        var build = run(project, "build");
        assertEquals(0, build.code, build.output);

        var appDir = project.resolve("target/blade-build/app");
        List<Path> jars;
        try (var stream = Files.list(appDir)) {
            jars = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".jar"))
                    .sorted()
                    .toList();
        }
        assertTrue(jars.stream().anyMatch(p -> p.getFileName().toString().startsWith("angus-mail-")), jars::toString);
        assertTrue(jars.stream().anyMatch(p -> p.getFileName().toString().startsWith("jakarta.mail-api-")), jars::toString);
        assertTrue(jars.stream().anyMatch(p -> p.getFileName().toString().startsWith("oauth2-oidc-sdk-")), jars::toString);
        assertTrue(jars.stream().anyMatch(p -> p.getFileName().toString().startsWith("nimbus-jose-jwt-")), jars::toString);

        var modules = Build.detectModules(jars);
        assertFalse(modules.contains("java.se"), "detectModules must not fall back to java.se: " + modules);
        assertFalse(modules.contains("java.desktop"), "detectModules must not pull in java.desktop: " + modules);
        assertTrue(modules.contains("java.logging"), "detectModules must include java.logging: " + modules);

        var release = Files.readString(project.resolve("target/blade-build/java/release"));
        var modulesLine = release.lines()
                .filter(l -> l.startsWith("MODULES="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing MODULES line in java/release:\n" + release));
        var releaseModules = List.of(modulesLine.substring("MODULES=".length()).replace("\"", "").trim().split("\\s+"));
        assertFalse(releaseModules.contains("java.desktop"), "jlink release must not include java.desktop:\n" + release);
        assertFalse(releaseModules.contains("java.se"), "jlink release must not include java.se:\n" + release);
        assertTrue(releaseModules.contains("java.logging"), "jlink release must include java.logging:\n" + release);
    }

    @Test
    void docsListsReadsAndSearchesOffline() throws Exception {
        assertEquals(63, Docs.PAGES.size());
        var list = run(dir, "docs");
        assertEquals(0, list.code, list.output);
        for (var slug : Docs.PAGES) {
            assertTrue(list.output.contains(slug), "Missing slug in blade docs list: " + slug);
        }

        // Verify all 66 bundled pages load cleanly offline.
        for (var slug : Docs.PAGES) {
            var page = run(dir, "docs", slug);
            assertEquals(0, page.code, slug + ": " + page.output);
            assertTrue(page.output.startsWith("# "), slug + " should start with H1: " + page.output);
            assertFalse(page.output.contains("3.0 design " + "draft"), slug + " still has draft banner");
        }

        var login = run(dir, "docs", "login");
        assertEquals(0, login.code, login.output);
        assertTrue(login.output.contains("# Login and sessions") && login.output.contains("@Read"), login.output);

        var found = run(dir, "docs", "--find", "refund");
        assertEquals(0, found.code, found.output);
        assertTrue(found.output.contains("support-agent") && found.output.toLowerCase().contains("refund"), found.output);

        var foundEq = run(dir, "docs", "--find=refund");
        assertEquals(0, foundEq.code, foundEq.output);
        assertTrue(foundEq.output.contains("support-agent"), foundEq.output);

        var noMatch = run(dir, "docs", "--find", "no-such-blade-token-xyz");
        assertEquals(0, noMatch.code, noMatch.output);
        assertTrue(noMatch.output.contains("No docs matched"), noMatch.output);

        var missing = run(dir, "docs", "does-not-exist");
        assertEquals(1, missing.code, missing.output);
        assertTrue(missing.output.contains("Unknown doc page") && !missing.output.contains("\tat "), missing.output);
    }

    @Test
    void newCreatesFullAndApiProjectsAndValidatesNames() throws Exception {
        var full = run(dir, "new", "my-shop");
        assertEquals(0, full.code, full.output);
        var shop = dir.resolve("my-shop");
        assertTrue(Files.isExecutable(shop.resolve("blade")));
        assertTrue(Files.isRegularFile(shop.resolve("blade.cmd")));
        var pom = Files.readAllLines(shop.resolve("pom.xml"));
        assertTrue(pom.size() < 25, "pom.xml lines=" + pom.size());
        assertTrue(String.join("\n", pom).contains("<maven.compiler.release>27</maven.compiler.release>"));
        assertTrue(Files.isRegularFile(shop.resolve("src/main/java/myshop/Items.java")));
        assertTrue(Files.isRegularFile(shop.resolve("src/main/resources/db/001-start.sql")));
        assertTrue(Files.isRegularFile(shop.resolve("src/main/resources/db/sample.sql")));
        assertTrue(Files.isRegularFile(shop.resolve("src/test/java/myshop/ItemsTest.java")));
        var dockerfile = Files.readString(shop.resolve("Dockerfile"));
        assertTrue(dockerfile.contains("./blade build") && dockerfile.contains("debian:stable-slim")
                && dockerfile.contains("HEALTHCHECK"), dockerfile);
        var compose = Files.readString(shop.resolve("compose.yaml"));
        assertTrue(compose.contains("BLADE_PROXIES: ${BLADE_PROXIES:-0}"), compose);
        var agents = Files.readString(shop.resolve("AGENTS.md"));
        assertTrue(agents.contains("own instructions come before this file") && agents.contains("./blade check")
                && agents.contains("./blade docs"), agents);
        assertTrue(Files.readString(shop.resolve("CLAUDE.md")).contains("AGENTS.md"));
        assertTrue(Files.readString(shop.resolve(".mcp.json")).contains("\"./blade\""));
        assertTrue(Files.readString(shop.resolve(".codex/config.toml")).contains("command = \"./blade\""));
        assertTrue(Files.readString(shop.resolve(".gemini/settings.json")).contains("\"./blade\""));
        assertTrue(Files.readString(shop.resolve(".github/workflows/check.yml")).contains("./blade check"));
        assertTrue(Files.isRegularFile(shop.resolve("web/package.json")));
        assertTrue(Files.isRegularFile(shop.resolve("web/src/blade.ts")));
        assertTrue(Files.isRegularFile(shop.resolve("web/src/routes/login.tsx")));
        assertFalse(Files.exists(shop.resolve("web/node_modules")));
        assertTrue(Files.readString(shop.resolve(".dockerignore")).lines().toList().containsAll(List.of(".env", "data")));

        var api = run(dir, "new", "my_api", "--api");
        assertEquals(0, api.code, api.output);
        assertTrue(Files.isRegularFile(dir.resolve("my_api/pom.xml")));
        assertFalse(Files.exists(dir.resolve("my_api/web")));

        for (var bad : List.of("123bad", "class", "../evil", "my-shop")) {
            var fail = run(dir, "new", bad);
            assertEquals(1, fail.code, bad + ": " + fail.output);
            assertFalse(fail.output.contains("\tat "), fail.output);
        }
    }

    @Test
    void checkFormatsTestNamesAsSentencesAndReportsFailures() throws Exception {
        assertEquals("A guest who does not pay loses the slot after a day",
                Check.sentence("aGuestWhoDoesNotPayLosesTheSlotAfterADay"));
        assertEquals("A URL and HTTP server work",
                Check.sentence("aURLAndHTTPServerWork()"));

        var project = dir.resolve("checked");
        write(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>test</groupId>
                    <artifactId>checked</artifactId>
                    <version>1</version>
                    <properties>
                        <maven.compiler.release>27</maven.compiler.release>
                        <maven.compiler.parameters>true</maven.compiler.parameters>
                        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>org.junit.jupiter</groupId>
                            <artifactId>junit-jupiter</artifactId>
                            <version>5.13.1</version>
                            <scope>test</scope>
                        </dependency>
                    </dependencies>
                    <build>
                        <plugins>
                            <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.14.0</version></plugin>
                            <plugin><artifactId>maven-surefire-plugin</artifactId><version>3.5.3</version></plugin>
                        </plugins>
                    </build>
                </project>
                """);
        write(project.resolve("src/test/java/checked/DemoTest.java"), """
                package checked;
                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.assertTrue;
                class DemoTest {
                    @Test
                    void aGuestWhoDoesNotPayLosesTheSlotAfterADay() {
                        assertTrue(true);
                    }
                }
                """);
        write(project.resolve("web/package.json"), """
                {
                  "name": "checked-web",
                  "private": true,
                  "scripts": {
                    "check": "node -e \\"console.log('web-check-ok')\\""
                  }
                }
                """);

        var pass = run(project, "check");
        assertEquals(0, pass.code, pass.output);
        assertTrue(pass.output.contains("✓ A guest who does not pay loses the slot after a day"), pass.output);
        assertTrue(pass.output.contains("All 1 checks passed"), pass.output);
        if (Build.findExecutable("npm") != null) {
            assertTrue(pass.output.contains("web-check-ok"), pass.output);
        }

        write(project.resolve("src/test/java/checked/DemoTest.java"), """
                package checked;
                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.assertTrue;
                class DemoTest {
                    @Test
                    void aBrokenRuleFailsWithCross() {
                        assertTrue(false);
                    }
                }
                """);
        var fail = run(project, "check");
        assertEquals(1, fail.code, fail.output);
        assertTrue(fail.output.contains("✗ A broken rule fails with cross"), fail.output);
    }

    @Test
    void dbRunsSqlAndResetPreservesBladeSettings() throws Exception {
        var project = dir.resolve("dbproj");
        write(project.resolve("src/main/resources/db/001-start.sql"), """
                create table item(
                    id bigint generated always as identity primary key,
                    title text not null
                );
                """);
        write(project.resolve("src/main/resources/db/sample.sql"), """
                insert into item(title) values('First sample');
                """);

        var reset1 = run(project, "db", "reset");
        assertEquals(0, reset1.code, reset1.output);
        assertTrue(reset1.output.contains("1 migration(s)") && reset1.output.contains("sample.sql"), reset1.output);

        var select1 = run(project, "db", "--sql", "select title from item order by id");
        assertEquals(0, select1.code, select1.output);
        assertTrue(select1.output.contains("First sample"), select1.output);

        var setupSettings = run(project, "db", "--sql", """
                create table blade_settings(name text primary key, value text not null);
                insert into blade_settings(name, value) values('shop', '{"open":true}');
                insert into item(title) values('Extra item');
                """);
        assertEquals(0, setupSettings.code, setupSettings.output);

        var reset2 = run(project, "db", "reset");
        assertEquals(0, reset2.code, reset2.output);
        assertTrue(reset2.output.contains("kept 1 blade_settings row(s)"), reset2.output);

        var checkItems = run(project, "db", "--sql", "select count(*)::int as cnt from item");
        assertEquals(0, checkItems.code, checkItems.output);
        assertTrue(checkItems.output.contains("\n1\n") || checkItems.output.strip().endsWith("1"), checkItems.output);

        var checkSettings = run(project, "db", "--sql", "select value from blade_settings where name = 'shop'");
        assertEquals(0, checkSettings.code, checkSettings.output);
        assertTrue(checkSettings.output.contains("{\"open\":true}"), checkSettings.output);
    }

    @Test
    void buildCreatesJlinkBundleAotCacheAndSingleFile() throws Exception {
        var project = dir.resolve("bundle");
        write(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>test</groupId>
                    <artifactId>bundleapp</artifactId>
                    <version>1</version>
                    <properties>
                        <maven.compiler.release>27</maven.compiler.release>
                        <maven.compiler.parameters>true</maven.compiler.parameters>
                        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>org.postgresql</groupId>
                            <artifactId>postgresql</artifactId>
                            <version>42.7.15</version>
                        </dependency>
                        <dependency>
                            <groupId>com.zaxxer</groupId>
                            <artifactId>HikariCP</artifactId>
                            <version>7.1.0</version>
                        </dependency>
                    </dependencies>
                    <build>
                        <plugins>
                            <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.14.0</version></plugin>
                        </plugins>
                    </build>
                </project>
                """);
        write(project.resolve("src/main/java/bundle/Main.java"), """
                package bundle;

                import com.sun.net.httpserver.HttpServer;
                import com.zaxxer.hikari.HikariConfig;
                import java.net.InetSocketAddress;
                import java.nio.charset.StandardCharsets;

                public class Main {
                    public static void main(String[] args) throws Exception {
                        var cfg = new HikariConfig();
                        cfg.setPoolName("test");
                        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "9000"));
                        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
                        server.createContext("/health", ex -> {
                            var body = "ok".getBytes(StandardCharsets.UTF_8);
                            ex.sendResponseHeaders(200, body.length);
                            try (var out = ex.getResponseBody()) {
                                out.write(body);
                            }
                        });
                        server.start();
                        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
                        System.out.println("ready " + cfg.getPoolName());
                    }
                }
                """);
        write(project.resolve("web/package.json"), """
                {
                  "name": "bundle-web",
                  "private": true,
                  "scripts": {
                    "build": "node -e \\"const fs=require('fs');fs.mkdirSync('dist',{recursive:true});fs.writeFileSync('dist/index.html','<h1>hi</h1>');\\""
                  }
                }
                """);

        var build = run(project, "build", "--file");
        assertEquals(0, build.code, build.output);

        var out = project.resolve("target/blade-build");
        assertTrue(Files.isRegularFile(out.resolve("app/app.jar")));
        assertTrue(Files.isRegularFile(out.resolve("java/bin/java")));
        assertTrue(Files.isExecutable(out.resolve("run")));
        assertTrue(Files.isRegularFile(out.resolve("app.aot")), "AOT cache should be created when app listens on PORT");
        if (Build.findExecutable("npm") != null) {
            assertTrue(Files.isRegularFile(out.resolve("app/web/dist/index.html")));
        }

        var runScript = Files.readString(out.resolve("run"));
        assertTrue(runScript.contains("-XX:AOTCache=") && runScript.contains("-XX:AOTCacheOutput="), runScript);

        var singleFile = out.resolve("bundleapp");
        assertTrue(Files.isExecutable(singleFile));
        long size = Files.size(singleFile);
        assertTrue(size > 20_000_000L && size < 30_000_000L, "Expected ~25MB single file, got " + size);

        // Verify the self-extracting file runs and serves HTTP.
        int port = freePort();
        var bladeHome = dir.resolve("unpack-home");
        var pb = new ProcessBuilder(singleFile.toAbsolutePath().toString())
                .redirectErrorStream(true);
        pb.environment().put("BLADE_HOME", bladeHome.toString());
        pb.environment().put("PORT", String.valueOf(port));
        var proc = pb.start();
        try {
            assertEquals("ok", awaitGet(port, "/health"));
        } finally {
            proc.destroy();
            if (!proc.waitFor(10, TimeUnit.SECONDS)) proc.destroyForcibly().waitFor();
        }
    }

    @Test
    void buildDegradesGracefullyWhenAotTrainingFails() throws Exception {
        var project = dir.resolve("failing-aot");
        write(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>test</groupId>
                    <artifactId>noaot</artifactId>
                    <version>1</version>
                    <properties>
                        <maven.compiler.release>27</maven.compiler.release>
                        <maven.compiler.parameters>true</maven.compiler.parameters>
                        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                    </properties>
                    <build>
                        <plugins>
                            <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.14.0</version></plugin>
                        </plugins>
                    </build>
                </project>
                """);
        write(project.resolve("src/main/java/noaot/Main.java"), """
                package noaot;
                public class Main {
                    public static void main(String[] args) {
                        System.err.println("DATABASE_URL missing");
                        System.exit(1);
                    }
                }
                """);

        var build = run(project, "build");
        assertEquals(0, build.code, build.output);
        assertTrue(build.output.contains("AOT training skipped"), build.output);
        assertTrue(Files.isExecutable(project.resolve("target/blade-build/run")));
        assertFalse(Files.exists(project.resolve("target/blade-build/app.aot")));
    }

    @Test
    void clientGeneratesTypedTsAndRunSyncsWebClientOnlyOnChange() throws Exception {
        var repo = dir.resolve("local-repo");
        prepareLocalBladeRepo(repo);

        var project = dir.resolve("client-app");
        write(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>test</groupId>
                    <artifactId>clientapp</artifactId>
                    <version>1</version>
                    <properties>
                        <maven.compiler.release>27</maven.compiler.release>
                        <maven.compiler.parameters>true</maven.compiler.parameters>
                        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                    </properties>
                    <repositories>
                        <repository>
                            <id>local-blade</id>
                            <url>%s</url>
                        </repository>
                    </repositories>
                    <dependencies>
                        <dependency>
                            <groupId>dev.bladejava</groupId>
                            <artifactId>blade</artifactId>
                            <version>3.0.0-test</version>
                        </dependency>
                    </dependencies>
                    <build>
                        <plugins>
                            <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.14.0</version></plugin>
                        </plugins>
                    </build>
                </project>
                """.formatted(repo.toUri().toString()));
        var itemsFile = project.resolve("src/main/java/demo/Items.java");
        write(itemsFile, """
                package demo;

                import dev.bladejava.Read;
                import dev.bladejava.Write;
                import java.util.List;
                import static dev.bladejava.Who.EVERYONE;

                public class Items {
                    public record Item(long id, String title) {}

                    @Read(EVERYONE)
                    public List<Item> list() {
                        return List.of(new Item(1, "Milk"));
                    }

                    @Write(EVERYONE)
                    public Item add(String title) {
                        return new Item(2, title);
                    }
                }
                """);

        // 1. blade client <FILE> supports relative nested paths and creates parent directories.
        var generated = run(project, "client", "out/nested/blade.ts");
        assertEquals(0, generated.code, generated.output);
        var tsPath = project.resolve("out/nested/blade.ts");
        assertTrue(Files.isRegularFile(tsPath));
        var ts = Files.readString(tsPath);
        assertTrue(ts.contains("export type Item = { readonly id: number; readonly title: string };"), ts);
        assertTrue(ts.contains("list: call<Item[]>(\"items.list\", \"read\", \"GET /api/items/list\")"), ts);
        assertTrue(ts.contains("add: action<ItemsAddInput, Item>(\"items.add\", \"write\", \"POST /api/items/add\")"), ts);

        // --react writes the hooks beside it, which import it by its name.
        var react = run(project, "client", "out/react/api.ts", "--react");
        assertEquals(0, react.code, react.output);
        assertTrue(Files.readString(project.resolve("out/react/api.react.ts")).contains("from \"./api\";"), react.output);
        assertFalse(Files.exists(project.resolve("out/nested/blade.react.ts")));

        // Missing file argument -> clear failure.
        var badArgs = run(project, "client");
        assertEquals(1, badArgs.code, badArgs.output);
        assertTrue(badArgs.output.contains("Usage: blade client <file>") && !badArgs.output.contains("\tat "), badArgs.output);

        // 2. blade run syncs web/src/blade.ts on startup and recompile only when content changes.
        write(project.resolve("src/main/java/demo/Main.java"), """
                package demo;

                import com.sun.net.httpserver.HttpServer;
                import java.net.InetSocketAddress;
                import java.nio.charset.StandardCharsets;

                public class Main {
                    public static void main(String[] args) throws Exception {
                        int port = Integer.parseInt(System.getenv("PORT"));
                        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
                        server.createContext("/health", ex -> {
                            var body = "ok".getBytes(StandardCharsets.UTF_8);
                            ex.sendResponseHeaders(200, body.length);
                            try (var out = ex.getResponseBody()) {
                                out.write(body);
                            }
                        });
                        server.start();
                        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
                        System.out.println("running-v1");
                        Thread.sleep(60000);
                    }
                }
                """);
        Files.createDirectories(project.resolve("web"));
        var webTs = project.resolve("web/src/blade.ts");
        int port = freePort();
        var log = dir.resolve("run-sync.log");
        var pb = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + HOME, "-jar", Path.of("target", "blade-cli.jar").toAbsolutePath().toString(), "run")
                .directory(project.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        pb.environment().put("DATABASE_URL", "postgres://elsewhere/clientapp");
        pb.environment().put("PORT", String.valueOf(port));
        pb.environment().remove("BLADE_DATA");
        var proc = pb.start();
        try {
            awaitFile(webTs, Duration.ofSeconds(60));
            var initialTs = Files.readString(webTs);
            assertTrue(initialTs.contains("list: call<Item[]>(\"items.list\", \"read\", \"GET /api/items/list\")"), initialTs);
            var mtimeBefore = Files.getLastModifiedTime(webTs);

            // Recompile with unchanged action signatures -> web/src/blade.ts must not be rewritten.
            Thread.sleep(50);
            write(project.resolve("src/main/java/demo/Main.java"),
                    Files.readString(project.resolve("src/main/java/demo/Main.java")).replace("running-v1", "running-v2"));
            awaitLog(log, "running-v2", Duration.ofSeconds(60));
            assertEquals(mtimeBefore, Files.getLastModifiedTime(webTs), "web/src/blade.ts should not be touched when unchanged");

            // Add a new action -> web/src/blade.ts updates.
            write(itemsFile, Files.readString(itemsFile).replace("@Write(EVERYONE)", """
                    @Read(EVERYONE)
                    public int countItems() {
                        return 1;
                    }

                    @Write(EVERYONE)"""));
            awaitCondition("web/src/blade.ts updated with countItems", () -> {
                try {
                    return Files.readString(webTs).contains("countItems: call<number>(\"items.countItems\", \"read\", \"GET /api/items/countItems\")");
                } catch (IOException e) {
                    return false;
                }
            }, Duration.ofSeconds(60), log);
            awaitCondition("data/port written", () -> {
                try {
                    return Files.isRegularFile(project.resolve("data/port"))
                            && Files.readString(project.resolve("data/port")).strip().equals(String.valueOf(port));
                } catch (IOException e) {
                    return false;
                }
            }, Duration.ofSeconds(15), log);
        } finally {
            proc.destroy();
            if (!proc.waitFor(15, TimeUnit.SECONDS)) proc.destroyForcibly().waitFor();
        }
        assertFalse(Files.exists(project.resolve("data/port")), "data/port should be removed on shutdown");

        // 3. blade build writes web/src/blade.ts from the methods as they are now, before it builds the page.
        Files.writeString(webTs, "// stale\n");
        write(project.resolve("web/package.json"), "{\"name\": \"client-web\", \"private\": true}");
        var build = run(project, "build");
        assertEquals(0, build.code, build.output);
        assertTrue(Files.readString(webTs).contains("countItems"), Files.readString(webTs));
    }

    @Test
    void mcpBridgesStdioToLocalHttpAndReportsErrors() throws Exception {
        // Error: no data/port in directory.
        var emptyProj = dir.resolve("mcp-empty");
        Files.createDirectories(emptyProj);
        var missing = run(emptyProj, "mcp");
        assertEquals(1, missing.code, missing.output);
        assertTrue(missing.output.contains("No running Blade program found") && !missing.output.contains("\tat "), missing.output);

        // Error: invalid port in data/port.
        var badProj = dir.resolve("mcp-bad-port");
        write(badProj.resolve("data/port"), "not-a-number");
        var badPort = run(badProj, "mcp");
        assertEquals(1, badPort.code, badPort.output);
        assertTrue(badPort.output.contains("Invalid port") && !badPort.output.contains("\tat "), badPort.output);

        // Error: unexpected CLI arguments.
        var badArg = run(emptyProj, "mcp", "--extra");
        assertEquals(1, badArg.code, badArg.output);
        assertTrue(badArg.output.contains("Usage: blade mcp"), badArg.output);

        // Happy path: mock HTTP /mcp server verifies secret header, Content-Type, request/response, and 202 notification.
        var seenSecrets = new CopyOnWriteArrayList<String>();
        var seenTypes = new CopyOnWriteArrayList<String>();
        var seenBodies = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", ex -> {
            seenSecrets.add(String.valueOf(ex.getRequestHeaders().getFirst("X-Blade-Mcp-Secret")));
            seenTypes.add(String.valueOf(ex.getRequestHeaders().getFirst("Content-Type")));
            var body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seenBodies.add(body);
            if (body.contains("\"notifications/initialized\"")) {
                ex.sendResponseHeaders(202, -1);
                ex.close();
                return;
            }
            var reply = body.contains("\"tools/list\"")
                    ? "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"tools\":[{\"name\":\"items\"}]}}"
                    : "{\"jsonrpc\":\"2.0\",\"id\":\"call-2\",\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}}";
            var bytes = reply.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            try (var out = ex.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        try {
            var mcpProj = dir.resolve("mcp-live");
            write(mcpProj.resolve("data/port"), String.valueOf(server.getAddress().getPort()));
            write(mcpProj.resolve("data/mcp-secret"), "local-secret-123\n");

            var input = String.join("\n",
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}",
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
                    "{\"jsonrpc\":\"2.0\",\"id\":\"call-2\",\"method\":\"tools/call\",\"params\":{\"name\":\"items\",\"arguments\":{}}}")
                    + "\n";
            var res = runWithStdin(mcpProj, input, "mcp");
            assertEquals(0, res.code, res.output);
            var lines = res.output.lines().filter(l -> !l.isBlank()).toList();
            assertEquals(2, lines.size(), "Expected 2 stdout responses (notification yields none): " + res.output);
            assertTrue(lines.get(0).contains("\"id\":1") && lines.get(0).contains("\"items\""), lines.get(0));
            assertTrue(lines.get(1).contains("\"id\":\"call-2\"") && lines.get(1).contains("\"ok\""), lines.get(1));

            assertEquals(3, seenBodies.size());
            assertEquals(List.of("local-secret-123", "local-secret-123", "local-secret-123"), seenSecrets);
            assertEquals(List.of("application/json", "application/json", "application/json"), seenTypes);

            // Also verify scanning *.port when data/port is absent.
            var scanProj = dir.resolve("mcp-scan");
            write(scanProj.resolve("data/server.port"), String.valueOf(server.getAddress().getPort()));
            var scanRes = runWithStdin(scanProj, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}\n", "mcp");
            assertEquals(0, scanRes.code, scanRes.output);
            assertTrue(scanRes.output.contains("\"items\""), scanRes.output);
        } finally {
            server.stop(0);
        }

        // Connection failure to dead port emits JSON-RPC error on stdout and diagnostic on stderr.
        int closedPort = freePort();
        var deadProj = dir.resolve("mcp-dead");
        write(deadProj.resolve("data/port"), String.valueOf(closedPort));
        var deadRes = runWithStdin(deadProj, "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/list\"}\n", "mcp");
        assertEquals(0, deadRes.code, deadRes.output);
        assertTrue(deadRes.output.contains("\"id\":9") && deadRes.output.contains("\"error\"")
                && deadRes.output.contains("-32000"), deadRes.output);
    }

    /** Without any test of its own, blade check still starts the program, and what was deleted from src is gone. */
    @Test
    void checkStartsTheProgramAndForgetsDeletedFiles() throws Exception {
        var project = bladeApp("started");
        var ok = run(project, "check");
        assertEquals(0, ok.code, ok.output);
        assertTrue(ok.output.contains("It starts"), ok.output);

        var lost = project.resolve("src/main/java/started/Lost.java");
        write(lost, """
                package started;

                import dev.bladejava.Db;
                import dev.bladejava.Read;
                import java.util.List;
                import static dev.bladejava.Who.EVERYONE;

                public class Lost {
                    @Read(EVERYONE)
                    public List<String> lost() { return Db.list(String.class, "select title from lost"); }
                }
                """);
        var wrongSql = run(project, "check");
        assertEquals(1, wrongSql.code, wrongSql.output);
        assertTrue(wrongSql.output.contains("relation \"lost\" does not exist") && !wrongSql.output.contains("\tat "), wrongSql.output);

        Files.delete(lost);
        var change = project.resolve("src/main/resources/db/002.sql");
        var test = project.resolve("src/test/java/started/BrokenTest.java");
        write(change, "create table broken(");
        assertEquals(1, run(project, "check").code);
        Files.delete(change);
        write(test, """
                package started;

                class BrokenTest {
                    @org.junit.jupiter.api.Test
                    void fails() { throw new AssertionError("deleted"); }
                }
                """);
        assertEquals(1, run(project, "check").code);
        Files.delete(test);
        var clean = run(project, "check");
        assertEquals(0, clean.code, clean.output);
    }

    /** The agent that blade mcp connects is the first admin, and blade run forgets a deleted migration. */
    @Test
    void mcpIsTheFirstAdminOfTheProgramThatRuns() throws Exception {
        var project = bladeApp("agent");
        write(project.resolve("target/classes/db/000-deleted.sql"), "this is no sql");
        int port = freePort();
        var log = dir.resolve("agent.log");
        var command = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Duser.home=" + HOME, "-jar",
                Path.of("target", "blade-cli.jar").toAbsolutePath().toString(), "run")
                .directory(project.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        command.environment().keySet().removeAll(List.of("DATABASE_URL", "BLADE_DATA", "BLADE_URL"));
        command.environment().put("PORT", String.valueOf(port));
        var running = command.start();
        try {
            awaitFile(project.resolve("data/port"), Duration.ofMinutes(3));
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/blade/signup")).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Ann\",\"email\":\"ann@example.com\",\"password\":\"correct-horse-1\"}")).build();
            try (var client = HttpClient.newHttpClient()) {
                var signedUp = client.send(request, BodyHandlers.ofString());
                assertEquals(200, signedUp.statusCode(), signedUp.body());
            }
            var answer = runWithStdin(project, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"account_whoAmI\"}}\n", "mcp");
            assertEquals(0, answer.code, answer.output);
            assertTrue(answer.output.contains("Ann, an admin"), answer.output + Files.readString(log));
        } finally {
            running.destroy();
            if (!running.waitFor(20, TimeUnit.SECONDS)) running.destroyForcibly().waitFor();
        }
    }

    /** A project with the Blade of this repository. */
    private Path bladeApp(String name) throws IOException {
        var repo = dir.resolve("local-repo");
        prepareLocalBladeRepo(repo);
        var project = dir.resolve(name);
        write(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>test</groupId>
                    <artifactId>%s</artifactId>
                    <version>1</version>
                    <properties>
                        <maven.compiler.release>27</maven.compiler.release>
                        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                    </properties>
                    <repositories><repository><id>local-blade</id><url>%s</url></repository></repositories>
                    <dependencies>
                        <dependency><groupId>dev.bladejava</groupId><artifactId>blade</artifactId><version>3.0.0-test</version></dependency>
                        <dependency><groupId>org.postgresql</groupId><artifactId>postgresql</artifactId><version>42.7.15</version></dependency>
                        <dependency><groupId>com.zaxxer</groupId><artifactId>HikariCP</artifactId><version>7.1.0</version></dependency>
                        <dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId><version>5.13.1</version><scope>test</scope></dependency>
                    </dependencies>
                    <build>
                        <plugins>
                            <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.14.0</version></plugin>
                            <plugin><artifactId>maven-surefire-plugin</artifactId><version>3.5.3</version></plugin>
                        </plugins>
                    </build>
                </project>
                """.formatted(name, repo.toUri()));
        write(project.resolve("src/main/resources/db/001.sql"), "create table note(text text not null)");
        write(project.resolve("src/main/java/" + name + "/Account.java"), """
                package %s;

                import dev.bladejava.Read;
                import dev.bladejava.User;
                import static dev.bladejava.Who.ANY_USER;

                public class Account {
                    @Read(ANY_USER)
                    public String whoAmI(User me) { return me.name() + (me.admin() ? ", an admin" : ""); }
                }
                """.formatted(name));
        return project;
    }

    private static Result run(Path cwd, String... args) throws IOException, InterruptedException {
        return runWithStdin(cwd, null, args);
    }

    private static Result runWithStdin(Path cwd, String stdin, String... args) throws IOException, InterruptedException {
        var cmd = new ArrayList<String>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        cmd.add("-Duser.home=" + HOME);
        cmd.add("-jar");
        cmd.add(Path.of("target", "blade-cli.jar").toAbsolutePath().toString());
        cmd.addAll(List.of(args));
        var pb = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true);
        pb.environment().remove("DATABASE_URL");
        pb.environment().remove("BLADE_DATA");
        pb.environment().remove("PORT");
        var p = pb.start();
        if (stdin != null) {
            try (var out = p.getOutputStream()) {
                out.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
        }
        var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Result(p.waitFor(), out);
    }

    private static void prepareLocalBladeRepo(Path repo) throws IOException {
        var version = "3.0.0-test";
        var cached = HOME.resolve(".m2/repository/dev/bladejava/blade/" + version);
        if (Files.exists(cached)) Project.delete(cached);
        var artifactDir = repo.resolve("dev/bladejava/blade/" + version);
        Files.createDirectories(artifactDir);
        var bladePom = Files.readString(Path.of("..", "blade", "pom.xml"));
        var depsStart = bladePom.indexOf("<dependencies>");
        var depsEnd = bladePom.indexOf("</dependencies>");
        var depsXml = bladePom.substring(depsStart, depsEnd + "</dependencies>".length())
                .replaceAll("(?s)<dependency>\\s*(?:(?!</dependency>).)*?<scope>test</scope>.*?</dependency>", "");
        Files.writeString(artifactDir.resolve("blade-" + version + ".pom"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>dev.bladejava</groupId>
                    <artifactId>blade</artifactId>
                    <version>%s</version>
                    %s
                </project>
                """.formatted(version, depsXml));

        var jarPath = artifactDir.resolve("blade-" + version + ".jar");
        var compiledBlade = Path.of("..", "blade", "target", "classes");
        if (Files.isDirectory(compiledBlade)) {
            try (var jar = new JarOutputStream(Files.newOutputStream(jarPath));
                    var files = Files.walk(compiledBlade)) {
                for (var file : files.filter(Files::isRegularFile).toList()) {
                    var name = compiledBlade.relativize(file).toString().replace('\\', '/');
                    jar.putNextEntry(new JarEntry(name));
                    Files.copy(file, jar);
                    jar.closeEntry();
                }
            }
            return;
        }

        // Fallback when blade-cli is built standalone without ../blade/target/classes.
        var stubSrc = repo.resolve("stub-src");
        var stubOut = repo.resolve("stub-classes");
        Files.createDirectories(stubOut);
        write(stubSrc.resolve("dev/bladejava/Who.java"), "package dev.bladejava; public enum Who { USER, EVERYONE }");
        write(stubSrc.resolve("dev/bladejava/Read.java"),
                "package dev.bladejava; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) public @interface Read { Who value() default Who.USER; }");
        write(stubSrc.resolve("dev/bladejava/Write.java"),
                "package dev.bladejava; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) public @interface Write { Who value() default Who.USER; }");
        write(stubSrc.resolve("dev/bladejava/Blade.java"), """
                package dev.bladejava;
                import java.nio.file.*;
                public class Blade {
                    public static void main(String[] args) throws Exception {
                        var out = Path.of(args[1]);
                        Files.createDirectories(out.getParent());
                        Files.writeString(out, "// stub blade.ts\\n");
                    }
                }
                """);
        var javac = ToolProvider.getSystemJavaCompiler();
        int rc = javac.run(null, null, null, "-d", stubOut.toString(),
                stubSrc.resolve("dev/bladejava/Who.java").toString(),
                stubSrc.resolve("dev/bladejava/Read.java").toString(),
                stubSrc.resolve("dev/bladejava/Write.java").toString(),
                stubSrc.resolve("dev/bladejava/Blade.java").toString());
        assertEquals(0, rc, "stub javac failed");
        try (var jar = new JarOutputStream(Files.newOutputStream(jarPath));
                var files = Files.walk(stubOut)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var name = stubOut.relativize(file).toString().replace('\\', '/');
                jar.putNextEntry(new JarEntry(name));
                Files.copy(file, jar);
                jar.closeEntry();
            }
        }
    }

    private static void awaitFile(Path file, Duration timeout) throws InterruptedException {
        awaitCondition("file " + file, () -> Files.isRegularFile(file), timeout, null);
    }

    private static void awaitLog(Path log, String text, Duration timeout) throws InterruptedException {
        awaitCondition("log containing " + text, () -> {
            try {
                return Files.isRegularFile(log) && Files.readString(log).contains(text);
            } catch (IOException e) {
                return false;
            }
        }, timeout, log);
    }

    private static void awaitCondition(String what, java.util.function.BooleanSupplier cond, Duration timeout, Path log)
            throws InterruptedException {
        var deadline = Instant.now().plus(timeout);
        while (!cond.getAsBoolean()) {
            if (!Instant.now().isBefore(deadline)) {
                String extra = "";
                if (log != null && Files.isRegularFile(log)) {
                    try {
                        extra = "\nLog:\n" + Files.readString(log);
                    } catch (IOException ignored) {}
                }
                assertTrue(false, "Timed out waiting for " + what + extra);
            }
            Thread.sleep(50);
        }
    }

    private static int freePort() throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.ofLiteral("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    private static String awaitGet(int port, String path) throws Exception {
        var deadline = Instant.now().plus(Duration.ofSeconds(15));
        try (var client = HttpClient.newHttpClient()) {
            while (Instant.now().isBefore(deadline)) {
                try {
                    var res = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
                            BodyHandlers.ofString());
                    if (res.statusCode() == 200) return res.body();
                } catch (IOException ignored) {
                    Thread.sleep(25);
                }
            }
        }
        throw new AssertionError("Server on port " + port + " did not answer 200");
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
