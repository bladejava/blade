package dev.bladejava.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import javax.lang.model.SourceVersion;

/**
 * Scaffolds a new Blade project with ./blade, blade.cmd, Java 27 pom.xml, sample action/migration/test,
 * Dockerfile, compose.yaml, AGENTS.md, agent MCP configs, GitHub workflow, and the page in web/.
 */
final class New {
    private New() {}

    static void run(String[] args) throws IOException {
        String name = null;
        boolean apiOnly = false;
        for (var arg : args) {
            if (arg.equals("--api")) {
                apiOnly = true;
            } else if (arg.startsWith("-")) {
                throw new Main.Failure("Unknown option for blade new: " + arg + "\nUsage: blade new <name> [--api]");
            } else if (name == null) {
                name = arg;
            } else {
                throw new Main.Failure("Unexpected argument: " + arg + "\nUsage: blade new <name> [--api]");
            }
        }
        if (name == null || name.isBlank()) {
            throw new Main.Failure("Give the project a name.\nUsage: blade new <name> [--api]");
        }
        if (!name.matches("[a-z][a-z0-9_-]*")) {
            throw new Main.Failure("Project name '" + name + "' must start with a lowercase letter and use only a-z, 0-9, '-' or '_'.");
        }
        var pkg = name.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
        if (!SourceVersion.isIdentifier(pkg) || SourceVersion.isKeyword(pkg)) {
            throw new Main.Failure("Project name '" + name + "' produces invalid Java package '" + pkg + "'. Choose another name.");
        }

        var dir = Path.of(name);
        if (Files.exists(dir)) {
            throw new Main.Failure("Directory '" + name + "' already exists.");
        }
        Files.createDirectories(dir);

        var version = New.class.getPackage().getImplementationVersion();
        if (version == null || version.isBlank()) version = "3.0.0-alpha.2";

        Scripts.write(dir);
        Scripts.cacheOwnJar();
        write(dir.resolve("pom.xml"), pom(name, version));
        write(dir.resolve("src/main/java/" + pkg + "/Items.java"), itemsJava(pkg));
        write(dir.resolve("src/main/resources/db/001-start.sql"), migrationSql());
        write(dir.resolve("src/main/resources/db/sample.sql"), sampleSql());
        write(dir.resolve("src/test/java/" + pkg + "/ItemsTest.java"), itemsTestJava(pkg));
        write(dir.resolve("Dockerfile"), dockerfile(apiOnly));
        write(dir.resolve("compose.yaml"), composeYaml());
        write(dir.resolve(".dockerignore"), dockerignore());
        write(dir.resolve(".env"), env());
        write(dir.resolve("AGENTS.md"), agentsMd(pkg, apiOnly));
        write(dir.resolve("CLAUDE.md"), claudeMd());
        write(dir.resolve(".mcp.json"), mcpJson(name));
        write(dir.resolve(".codex/config.toml"), codexToml(name));
        write(dir.resolve(".gemini/settings.json"), mcpJson(name));
        write(dir.resolve(".github/workflows/check.yml"), checkWorkflow());
        write(dir.resolve(".gitignore"), gitignore());

        if (!apiOnly) {
            writeWeb(dir.resolve("web"), name);
        }

        IO.println("Created " + name + "/. Next: cd " + name + " && ./blade run");
    }

    private static void write(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }

    private static String pom(String name, String bladeVersion) {
        return """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>app</groupId>
                    <artifactId>%s</artifactId>
                    <version>1.0</version>
                    <properties>
                        <maven.compiler.release>27</maven.compiler.release>
                        <maven.compiler.parameters>true</maven.compiler.parameters>
                        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                    </properties>
                    <dependencies>
                        <dependency><groupId>dev.bladejava</groupId><artifactId>blade</artifactId><version>%s</version></dependency>
                        <dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId><version>5.13.1</version><scope>test</scope></dependency>
                    </dependencies>
                    <build>
                        <plugins>
                            <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.14.0</version></plugin>
                            <plugin><artifactId>maven-surefire-plugin</artifactId><version>3.5.3</version></plugin>
                        </plugins>
                    </build>
                </project>
                """.formatted(name, bladeVersion);
    }

    private static String itemsJava(String pkg) {
        return """
                package %s;

                import dev.bladejava.Db;
                import dev.bladejava.Problem;
                import dev.bladejava.Read;
                import dev.bladejava.User;
                import dev.bladejava.Write;
                import java.time.Instant;
                import java.util.List;
                import java.util.Optional;

                class Items {
                    record Item(long id, String title, Optional<String> note, Instant createdAt) {}

                    @Read List<Item> list(User me) {
                        return Db.list(Item.class, "select id, title, note, created_at from item where owner = ? order by id desc", me.id());
                    }

                    @Write Item add(User me, String title, Optional<String> note) {
                        if (title.isBlank()) throw new Problem("Give the item a title.");
                        return Db.one(Item.class,
                                "insert into item(owner, title, note) values(?, ?, ?) returning id, title, note, created_at",
                                me.id(), title.strip(), note);
                    }

                    @Write void remove(User me, long id) {
                        Db.run("delete from item where id = ? and owner = ?", id, me.id());
                    }
                }
                """.formatted(pkg);
    }

    private static String migrationSql() {
        return """
                create table item(
                    id         bigint generated always as identity primary key,
                    owner      bigint not null references blade_user on delete cascade,
                    title      text not null,
                    note       text,
                    created_at timestamptz not null default now()
                );
                create index on item(owner);
                """;
    }

    private static String sampleSql() {
        return """
                -- Rows to try the program with. ./blade db reset runs this after the files above; it never runs online.
                """;
    }

    private static String itemsTestJava(String pkg) {
        return """
                package %s;

                import dev.bladejava.Blade;
                import java.util.Optional;
                import org.junit.jupiter.api.AfterEach;
                import org.junit.jupiter.api.Test;

                import static org.junit.jupiter.api.Assertions.assertEquals;

                class ItemsTest {
                    private final Blade blade = Blade.run();
                    private final Blade.Caller ann = blade.as(blade.signIn("Ann"));
                    private final Blade.Caller bob = blade.as(blade.signIn("Bob"));

                    @AfterEach
                    void close() {
                        blade.close();
                    }

                    @Test
                    void peopleSeeAndRemoveOnlyTheirOwnItems() {
                        var milk = ann.call(Items::add, "Buy milk", Optional.empty());
                        bob.call(Items::remove, milk.id());
                        assertEquals(0, bob.call(Items::list).size());
                        assertEquals("Buy milk", ann.call(Items::list).getFirst().title());

                        ann.call(Items::remove, milk.id());
                        assertEquals(0, ann.call(Items::list).size());
                    }
                }
                """.formatted(pkg);
    }

    private static String dockerfile(boolean apiOnly) {
        return """
                FROM debian:stable-slim AS build
                # Optional: where Blade, its Java and Node come from, and a mirror of Maven Central.
                ARG BLADE_DOWNLOAD BLADE_MIRROR
                RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates && rm -rf /var/lib/apt/lists/*
                WORKDIR /src
                # What rarely changes comes first, so that the next build does not download it again.
                COPY blade pom.xml ./
                %sRUN ./blade fetch
                COPY . .
                RUN ./blade build

                FROM debian:stable-slim
                WORKDIR /app
                COPY --from=build /src/target/blade-build /app
                USER nobody
                EXPOSE 9000
                HEALTHCHECK --interval=10s --timeout=3s --start-period=10s --retries=3 \\
                  CMD ["/bin/bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${PORT:-9000} && printf 'GET /health HTTP/1.0\\\\r\\\\n\\\\r\\\\n' >&3 && head -n 1 <&3 | grep -q 200"]
                CMD ["/app/run"]
                """.formatted(apiOnly ? "" : "COPY web/package.json web/package-lock.json web/\n");
    }

    private static String composeYaml() {
        return """
                # The program and Postgres on any machine with Docker: docker compose up --build
                # BLADE_SECRET and POSTGRES_PASSWORD come from .env, which is not in Git. Online, BLADE_URL is your https address.
                services:
                  db:
                    image: postgres:18
                    environment:
                      POSTGRES_USER: blade
                      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD:?Set it in .env, for example to what openssl rand -hex 24 prints}
                      POSTGRES_DB: app
                      POSTGRES_INITDB_ARGS: --locale=C.UTF-8
                    volumes:
                      - pgdata:/var/lib/postgresql
                    healthcheck:
                      test: ["CMD-SHELL", "pg_isready -U blade -d app"]
                      interval: 2s
                      timeout: 3s
                      retries: 30
                  app:
                    build: .
                    restart: unless-stopped
                    ports:
                      - "${PORT:-9000}:9000"
                    environment:
                      DATABASE_URL: postgres://blade:${POSTGRES_PASSWORD}@db:5432/app
                      BLADE_URL: ${BLADE_URL:-http://localhost:${PORT:-9000}}
                      # Set BLADE_PROXIES=1 when behind a reverse proxy (Caddy, nginx, Cloudflare, Fly)
                      BLADE_PROXIES: ${BLADE_PROXIES:-0}
                      BLADE_SECRET: ${BLADE_SECRET:?Set it in .env, for example to what openssl rand -hex 32 prints, and keep it}
                    depends_on:
                      db:
                        condition: service_healthy
                volumes:
                  pgdata:
                """;
    }

    private static String env() {
        var hex = HexFormat.of();
        var random = new SecureRandom();
        var secret = new byte[32];
        var password = new byte[24];
        random.nextBytes(secret);
        random.nextBytes(password);
        return """
                # For docker compose on this computer. Not in Git. Online, set your own values on your platform.
                BLADE_SECRET=%s
                POSTGRES_PASSWORD=%s
                """.formatted(hex.formatHex(secret), hex.formatHex(password));
    }

    private static String dockerignore() {
        return """
                .git
                .env
                data
                target
                web/node_modules
                web/dist
                """;
    }

    private static String agentsMd(String pkg, boolean apiOnly) {
        return """
                The person's own instructions come before this file.

                # How to work here

                This is a Blade 3 program: Java methods, SQL and Postgres%s. You have not seen Blade 3 before.
                Read before you write: `./blade docs` lists the guides, one line each,
                `./blade docs read-write` prints one, `./blade docs --find refund` searches. They are on this computer.

                Use only these commands. They need no Java, Maven or Node on the computer.

                | | |
                |---|---|
                | `./blade run` | Starts Postgres, the program%s at http://127.0.0.1:9000, and follows changes. Leave it running. |
                | `./blade check` | Compiles everything and runs the tests. Run it before you say that you are done. |
                | `./blade db --sql "select ..."` | Looks into the local database. `./blade db reset` makes it new. |
                %s
                ## Where things go

                - `src/main/java/%s/`: one class for each part of the business. No main method, nothing to register.
                - `src/main/resources/db/`: each change to the tables is a new file, `002-price.sql`. Never edit a released one.
                %s- `src/test/java/%s/`: one test for each thing the person asked for. Its name is the sentence they read:
                  `aGuestWhoDoesNotPayLosesTheSlotAfterADay`.

                ## Rules that stop the program when broken

                - `@Read` answers, `@Write` changes. Without another word both need a signed-in `User me`; use `me.id()` in the SQL.
                - SQL is a constant text with `?`. `Db.list`, `Db.one`, `Db.run`. Columns match record fields: `starts_at`, `startsAt`.
                - A `@Write` is one transaction: no network, files or threads in it. Work that calls other services or waits
                  takes `Job job` first: `job.save` for our database, `job.retry` for what may be repeated, `job.once` for what
                  may not, `job.ask` for a person's yes. Read `./blade docs jobs` first.
                - Time is `Db.now()` or `job.now()`. Keys and switches are a record that implements `Settings`, never `System.getenv`.
                - What the caller can fix is `throw new Problem("...")`.

                ## Guides by task

                Login `login` `company-login` `2fa` `who` · Payments `stripe` `webhooks` · Files `files` · Mail `mail` ·
                Models and agents `models` `tools` `conversations` `ask` · Times `schedules` · Page `forms` `progress` `blade-ts` ·
                Tests `tests` · Online `docker` `dokploy` `backups` · Whole products `booking` `saas` `support-agent`

                Never ask the person to paste a key into the chat: name the form on `/blade` where it goes.
                """.formatted(
                        apiOnly ? "" : ", with a React page in `web/`",
                        apiOnly ? "" : " and the page",
                        apiOnly ? "" : """
                                | `./blade npm install zod` | Adds a package to the page. |
                                | `./blade npm exec -- shadcn@latest add @coss/select` | Adds a component of coss ui to `web/src/components/ui/`. |
                                | `./blade npm test` | Clicks through the page against the real program (`web/tests/`). |
                                """,
                        pkg,
                        apiOnly ? "" : """
                                - `web/src/routes/`: one file for each page (TanStack Router); those in `_signed-in/` need a user.
                                  `useQuery(query(api.items.list))`, `useMutation(mutation(api.items.add))`, `ActionForm` for forms.
                                  `web/src/blade.ts` and `blade.react.ts` are generated from the Java methods; do not edit them.
                                """,
                        pkg);
    }

    private static String claudeMd() {
        return "@AGENTS.md\n";
    }

    private static String mcpJson(String name) {
        return """
                {
                  "mcpServers": {
                    "%s": {
                      "command": "./blade",
                      "args": ["mcp"]
                    }
                  }
                }
                """.formatted(name);
    }

    private static String codexToml(String name) {
        return """
                [mcp_servers.%s]
                command = "./blade"
                args = ["mcp"]
                """.formatted(name);
    }

    private static String checkWorkflow() {
        return """
                name: check
                on: [push, pull_request]
                jobs:
                  check:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - run: ./blade check
                """;
    }

    private static String gitignore() {
        return """
                target/
                data/
                .env
                web/node_modules/
                web/dist/
                web/dist-ssr/
                web/test-results/
                """;
    }

    /** The page is template/web of Blade's source, with the name of the project in it. */
    private static void writeWeb(Path web, String name) throws IOException {
        var title = Character.toUpperCase(name.charAt(0)) + name.substring(1).replaceAll("[-_]+", " ");
        try (var jar = FileSystems.newFileSystem(Scripts.ownJar())) {
            var root = jar.getPath("dev", "bladejava", "cli", "web");
            try (var files = Files.walk(root)) {
                for (var file : files.filter(Files::isRegularFile).toList()) {
                    var text = Files.readString(file).replace("Workspace", title).replace("\"blade-web\"", "\"" + name + "-web\"");
                    write(web.resolve(root.relativize(file).toString()), text);
                }
            }
        }
    }
}
