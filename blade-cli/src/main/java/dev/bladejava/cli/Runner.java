package dev.bladejava.cli;

import java.io.IOException;
import java.lang.ProcessBuilder.Redirect;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the last version that compiled and started running in a child process, on one port. A new version replaces
 * it; when the new one ends before it opens its port, the last working version is started again.
 */
final class Runner {
    /** Blade gives a running write ten seconds to finish. */
    private static final int STOP_SECONDS = 15;

    /** 9000 spells BLADE on a phone. */
    static final int DEFAULT_PORT = 9000;

    /** Where Blade listens: 127.0.0.1, whatever the computer prefers. */
    private static final InetAddress LOCAL = InetAddress.ofLiteral("127.0.0.1");

    private record Running(Process process, Project.Compiled compiled) {}

    private final Project project;
    private final int port;
    private final Path dataDir = Path.of(System.getenv().getOrDefault("BLADE_DATA", "data"));
    private String databaseUrl; // set before the first child starts; null when DATABASE_URL is already there

    // All guarded by this: the main thread and the shutdown hook use them.
    private Optional<Running> running = Optional.empty();
    private boolean started; // the running version has opened its port
    private boolean wrotePort;
    private Optional<Project.Compiled> working = Optional.empty(); // the last version that started, to go back to
    private Optional<Postgres> postgres = Optional.empty();
    private boolean stopping;

    Runner(Project project) throws IOException {
        this.project = project;
        port = port();
    }

    void run() throws IOException, InterruptedException {
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutDown));
        if (Web.exists()) {
            Files.createDirectories(Web.DIST); // the program looks for it when it starts
            Thread.ofVirtual().start(this::watchWeb);
        }
        startDatabase();
        Map<Path, FileTime> last = new HashMap<>();
        while (true) {
            var now = project.sources();
            if (!now.equals(last)) {
                Thread.sleep(50); // editors may save in several steps
                last = project.sources();
                restart();
            }
            check();
            Thread.sleep(100);
        }
    }

    /** Beside the program, so that a page that does not build stops nothing else. */
    private void watchWeb() {
        try {
            Web.install();
            Web.watch();
        } catch (IOException | InterruptedException | Main.Failure e) {
            System.err.println("The page is not being built: " + e.getMessage());
        }
    }

    /** The database stays up while the program restarts. */
    private void startDatabase() throws IOException, InterruptedException {
        var given = System.getenv("DATABASE_URL");
        if (given != null && !given.isBlank()) return;
        var local = Postgres.in(Path.of(System.getenv().getOrDefault("BLADE_DATA", "data")));
        synchronized (this) {
            postgres = Optional.of(local);
        }
        databaseUrl = local.start(); // outside the lock: Ctrl+C must work during the first download
    }

    private void restart() throws IOException, InterruptedException {
        var compiled = project.compile();
        if (compiled.isPresent()) {
            Client.sync(compiled.get());
            replace(compiled.get());
        } else {
            IO.println((isAlive() ? "The last working version is still running. " : "") + "Waiting for a change.\n");
        }
    }

    private synchronized boolean isAlive() {
        return running.isPresent() && running.get().process.isAlive();
    }

    private synchronized void replace(Project.Compiled compiled) throws IOException, InterruptedException {
        stop();
        if (stopping) {
            compiled.delete();
            return;
        }
        start(compiled);
    }

    private void start(Project.Compiled compiled) throws IOException {
        var classpath = compiled.writeArgsFile("blade.args");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Djava.util.logging.SimpleFormatter.format=%1$tT %4$s %5$s%6$s%n",
                "-Dblade.dev=true", "@" + classpath, Child.class.getName(), compiled.mainClass())
                .redirectOutput(Redirect.INHERIT).redirectError(Redirect.INHERIT);
        builder.environment().put("PORT", String.valueOf(port));
        if (databaseUrl != null) builder.environment().put("DATABASE_URL", databaseUrl);
        running = Optional.of(new Running(builder.start(), compiled));
        started = false;
    }

    /** Notices that the running version opened its port, or ended. */
    private synchronized void check() throws IOException {
        if (running.isEmpty() || stopping) return;
        var now = running.get();
        if (!started && listening()) {
            started = true;
            writePort();
            if (working.isPresent() && working.get() != now.compiled) working.get().delete();
            working = Optional.of(now.compiled);
            return;
        }
        if (now.process.isAlive()) return;
        running = Optional.empty();
        int code = now.process.exitValue();
        boolean kept = working.isPresent() && working.get() == now.compiled;
        if (!kept) now.compiled.delete();
        if (started || code == 0) {
            IO.println("The program ended" + (code == 0 ? "" : " with exit code " + code) + ". Waiting for a change.\n");
        } else if (working.isPresent() && !kept) {
            IO.println("This version did not start. The last working version starts again. Waiting for a change.\n");
            start(working.get());
        } else {
            IO.println("The program did not start. Waiting for a change.\n");
        }
    }

    /** The old version is stopped before the next one starts, so whoever answers here is the program. */
    private boolean listening() {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(LOCAL, port), 200);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Closing its input asks the child to stop; Process.destroy would kill it in the middle of a write on Windows. */
    private synchronized void stop() throws IOException, InterruptedException {
        if (running.isEmpty()) return;
        var now = running.get();
        now.process.getOutputStream().close();
        if (!now.process.waitFor(STOP_SECONDS, TimeUnit.SECONDS)) now.process.destroyForcibly().waitFor();
        if (working.isEmpty() || working.get() != now.compiled) now.compiled.delete();
        running = Optional.empty();
    }

    private void writePort() throws IOException {
        Files.createDirectories(dataDir);
        Files.writeString(dataDir.resolve("port"), String.valueOf(port), StandardCharsets.UTF_8);
        wrotePort = true;
    }

    private synchronized void shutDown() {
        stopping = true;
        try {
            stop();
            if (wrotePort) Files.deleteIfExists(dataDir.resolve("port"));
            if (working.isPresent()) working.get().delete();
            ProcessHandle.current().descendants().forEach(ProcessHandle::destroy); // Maven, if it is compiling
            if (postgres.isPresent()) postgres.get().stop();
        } catch (IOException | InterruptedException | Main.Failure e) {
            System.err.println("Could not stop cleanly: " + e.getMessage());
        }
    }

    /**
     * PORT, or 9000, or the next free one after it. It stays the same across restarts, so the open page keeps
     * working. The program listens on 127.0.0.1, so that is where it must be free.
     */
    private static int port() throws IOException {
        var text = System.getenv("PORT");
        int wanted;
        try {
            wanted = text == null || text.isBlank() ? DEFAULT_PORT : Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            wanted = -1;
        }
        if (wanted < 1 || wanted > 65535) {
            throw new Main.Failure("PORT is '" + text + "'. Set it to a number from 1 to 65535, or leave it out for "
                    + DEFAULT_PORT + ".");
        }
        int last = Math.min(wanted + 100, 65535);
        for (int port = wanted; port <= last; port++) {
            try (var socket = new ServerSocket(port, 1, LOCAL)) {
                if (port != wanted) IO.println("Port " + wanted + " is taken, so the program gets " + port + ".");
                return port;
            } catch (IOException e) {
                // taken: try the next
            }
        }
        throw new Main.Failure("Ports " + wanted + " to " + last + " are all taken. Set PORT to a free one.");
    }
}
