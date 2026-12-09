package dev.bladejava.internal.boot;

import dev.bladejava.User;
import dev.bladejava.internal.data.Rules;
import dev.bladejava.internal.data.Scratch;
import dev.bladejava.internal.model.Program;
import dev.bladejava.internal.parts.AccountActions;
import dev.bladejava.internal.run.BladeApp;
import dev.bladejava.internal.run.Jobs;
import dev.bladejava.internal.spi.Engine;
import dev.bladejava.internal.web.ClientCode;
import dev.bladejava.internal.web.Http;
import java.io.IOException;
import java.io.Serializable;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Optional;

/** Wires {@link BladeApp}, built-in {@link AccountActions}, and {@link Http}, and implements {@link Engine.Handle}. */
public final class BladeRuntime implements Engine.Handle {
    private final BladeApp app;
    private final Http http;
    private final Thread hook = new Thread(this::close, "blade-stop");

    public BladeRuntime(Program program, BladeApp.Config config, Runnable afterClose) {
        app = new BladeApp(program, config,
                (bladeApp, programActions) -> AccountActions.withOwn(programActions, bladeApp),
                afterClose);
        try {
            http = new Http(app, config.port());
            app.startLoop();
            http.start();
        } catch (RuntimeException e) {
            app.abortStartup();
            throw e;
        } catch (Exception e) {
            app.abortStartup();
            throw new IllegalStateException("Cannot use the database: " + e.getMessage(), e);
        }
        Runtime.getRuntime().addShutdownHook(hook);
    }

    public static void main(String... arguments) {
        try {
            if (arguments.length > 0 && arguments[0].equals("--client")) {
                if (arguments.length != 2 || arguments[1].isBlank()) {
                    throw new IllegalStateException("Usage: java -cp ... dev.bladejava.Blade --client <outPath>");
                }
                writeClient(Program.find(), Path.of(arguments[1]));
                return;
            }
            if (arguments.length > 0 && arguments[0].equals("--check")) {
                run().close();
                return;
            }
            var env = System.getenv();
            var url = env.get("DATABASE_URL");
            if (url == null) throw new IllegalStateException("DATABASE_URL is not set. `blade run` brings a database; elsewhere set postgres://user:password@host:5432/name");
            var alerts = Optional.ofNullable(env.get("BLADE_ALERT_URL")).filter(s -> !s.isBlank()).map(URI::create);
            var bladeUrl = Optional.ofNullable(env.get("BLADE_URL")).filter(s -> !s.isBlank());
            var otlp = Optional.ofNullable(env.get("OTEL_EXPORTER_OTLP_ENDPOINT")).filter(s -> !s.isBlank()).map(URI::create);
            boolean isOnline = bladeUrl.isPresent();
            if (!isOnline && !Boolean.getBoolean("blade.dev") && isContainer()) {
                throw new IllegalStateException("BLADE_URL is not set, and this is a container. Set it to the address people open, such as "
                        + "https://todo.example.com, or http://localhost:" + Engine.DEFAULT_PORT + " to try it out.");
            }
            int proxies = parseProxies(env.get("BLADE_PROXIES"), isOnline ? 1 : 0);
            var config = new BladeApp.Config(url, port(env.getOrDefault("PORT", String.valueOf(Engine.DEFAULT_PORT))), Jobs.PAUSES, alerts, false,
                    Optional.ofNullable(env.get("BLADE_FORCE_DB")), isOnline, Optional.ofNullable(env.get("BLADE_SECRET")),
                    env, Path.of(env.getOrDefault("BLADE_DATA", "data")), proxies, bladeUrl, Duration.ofMillis(500), otlp);
            var runtime = new BladeRuntime(Program.find(), config, () -> {});
            System.out.println("http://127.0.0.1:" + runtime.port());
        } catch (IllegalStateException | IOException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        }
    }

    public static BladeRuntime run(Object... instead) {
        var scratch = Scratch.make(System.getenv("DATABASE_URL"));
        try {
            return new BladeRuntime(Program.find(instead),
                    new BladeApp.Config(scratch.url(), 0, Jobs.PAUSES, Optional.empty(), true, Optional.empty(), false),
                    scratch::drop);
        } catch (RuntimeException e) {
            scratch.drop();
            throw e;
        }
    }

    public static void writeClient(Program program, Path out) throws IOException {
        var mistakes = new ArrayList<String>();
        var actions = program.actions(mistakes);
        var rules = new Rules(actions.values(), program);
        mistakes.addAll(rules.mistakes());
        if (!mistakes.isEmpty()) throw new IllegalStateException(String.join("\n", mistakes));
        ClientCode.write(out, AccountActions.withOwn(actions, null).values());
    }

    public Optional<String> firstAdminToken() {
        return app.firstAdminToken();
    }

    public BladeApp app() {
        return app;
    }

    @Override
    public String signIn(String name) {
        return app.signIn(name);
    }

    @Override
    public Object userForToken(String token) {
        return app.userForToken(token);
    }

    @Override
    public Object callAction(Object user, Serializable reference, Object[] arguments) {
        return app.callAction((User) user, reference, arguments);
    }

    @Override
    public void answer(boolean yes) {
        app.answer(yes);
    }

    @Override
    public void advance(Duration time) {
        app.advance(time);
    }

    @Override
    public int port() {
        return http.port();
    }

    @Override
    public void close() {
        try {
            app.close(deadline -> {
                try {
                    http.stop(deadline);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // Already shutting down.
            }
        }
    }

    private static boolean isContainer() {
        return ProcessHandle.current().pid() == 1 || System.getenv("KUBERNETES_SERVICE_HOST") != null
                || Files.exists(Path.of("/.dockerenv")) || Files.exists(Path.of("/run/.containerenv"));
    }

    private static int parseProxies(String value, int fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            int n = Integer.parseInt(value.strip());
            if (n >= 0 && n <= 20) return n;
        } catch (NumberFormatException ignored) {}
        throw new IllegalStateException("BLADE_PROXIES is '" + value + "'. It must be a number from 0 to 20.");
    }

    private static int port(String text) {
        try {
            int port = Integer.parseInt(text);
            if (port >= 0 && port <= 65535) return port;
        } catch (NumberFormatException ignored) {}
        throw new IllegalStateException("PORT is '" + text + "'. It must be a number from 0 to 65535.");
    }
}
