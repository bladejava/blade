package dev.bladejava.cli;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The Postgres that blade run keeps for a program when DATABASE_URL is not set. Its data is in BLADE_DATA/postgres:
 * the cluster, the password and the server's log. It listens on 127.0.0.1 only, and forces every commit to disk, as
 * Postgres does unless told otherwise.
 */
final class Postgres {
    /** The oldest major version that Blade supports in production, at its newest minor release. */
    static final String VERSION = "16.16.0";

    /** Of the jars with this version on Maven Central. */
    private static final Map<String, String> SHA256 = Map.of(
            "linux-amd64", "585c1697098e5fbc8716b26901cdb3a829e6f3be5b5efa13dfe87b7e5cc55f5b",
            "linux-arm64v8", "7cdd4ec403fda0ddfceca8862efad3b319b2e45bf7bee63235c632b8d45e3536",
            "darwin-amd64", "551a49cfc9997905b271bc49e06e5e55f2874e1606d8ff88993700520addab30",
            "darwin-arm64v8", "f8c8cbd962a25a15e918fe094813a9ad48e6c99e0c9e93a1cf98b986cb840dd7",
            "windows-amd64", "f9244f7a47415f8b777b6113b59209033de598965340926d992a70dcf3f557ad");

    /** Postgres refuses to run as root, so root hands it to the user nobody. */
    private static final List<String> AS_NOBODY = List.of("setpriv", "--reuid=65534", "--regid=65534", "--clear-groups");
    private static final String OWN_POSTGRES = "Or set DATABASE_URL to a Postgres you run.";

    private final String platform;
    private final boolean root;
    private final Path home;
    private final Path dir;
    private FileChannel lock; // open, and so locked, until this process ends
    private boolean stopped; // guarded by this

    private Postgres(String platform, boolean root, Path home, Path dir) {
        this.platform = platform;
        this.root = root;
        this.home = home;
        this.dir = dir;
    }

    /** Takes the data directory for this process. */
    static Postgres in(Path data) throws IOException, InterruptedException {
        var platform = platform();
        boolean root = platform.startsWith("linux") && (int) Files.getAttribute(Path.of("/proc/self"), "unix:uid") == 0;
        var home = root ? Path.of("/var/lib/blade") : Path.of(System.getProperty("user.home"), ".blade");
        data = data.toAbsolutePath().normalize();
        if (root) data = reachableByNobody(data, home);
        var postgres = new Postgres(platform, root, home, data.resolve("postgres"));
        postgres.lock();
        return postgres;
    }

    private static String platform() {
        var os = System.getProperty("os.name");
        var arch = System.getProperty("os.arch");
        // Alpine has another C library than these binaries need.
        var system = os.startsWith("Linux") && !Files.exists(Path.of("/etc/alpine-release")) ? "linux"
                : os.startsWith("Mac") ? "darwin" : os.startsWith("Windows") ? "windows" : "other";
        var platform = system + "-" + switch (arch) {
            case "amd64", "x86_64" -> "amd64";
            case "aarch64" -> "arm64v8";
            default -> arch;
        };
        if (!SHA256.containsKey(platform)) {
            throw new Main.Failure("Blade has no Postgres for " + os + " on " + arch
                    + ". Set DATABASE_URL to a Postgres you run.");
        }
        return platform;
    }

    /** The data directory asked for, or one under /var/lib/blade when nobody cannot get there, as under /root. */
    private static Path reachableByNobody(Path data, Path home) throws IOException, InterruptedException {
        var cannot = "Postgres refuses to run as root, and Blade could not hand it to the user nobody. "
                + "Run blade as an ordinary user. " + OWN_POSTGRES;
        try {
            if (!nobodyCan("true")) throw new Main.Failure(cannot);
        } catch (IOException e) {
            throw new Main.Failure(cannot + "\n" + e.getMessage()); // there is no setpriv
        }
        var existing = data;
        while (!Files.exists(existing)) existing = existing.getParent();
        if (nobodyCan("test", "-x", existing.toString())) return data;
        var instead = home.resolve("data").resolve(data.toString().substring(1).replace('/', '-'));
        IO.println("Running as root: the user nobody, who runs Postgres, cannot enter " + existing
                + ". The database is in " + instead);
        return instead;
    }

    private static boolean nobodyCan(String... command) throws IOException, InterruptedException {
        var all = Stream.concat(AS_NOBODY.stream(), Stream.of(command)).toList();
        return new ProcessBuilder(all).inheritIO().start().waitFor() == 0;
    }

    private void lock() throws IOException {
        Download.createShared(dir);
        keepToOwner(dir);
        if (root) giveToNobody(dir);
        lock = FileChannel.open(dir.resolve("lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        if (lock.tryLock() == null) {
            throw new Main.Failure("Another blade run is using " + dir
                    + ". Stop it first, or set BLADE_DATA to another directory.");
        }
    }

    /** The password and the data are for this user alone. On Windows, what is made inside inherits that. */
    private static void keepToOwner(Path dir) throws IOException {
        if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
            return;
        }
        // By name, not by the directory's owner, which for an administrator is the whole group.
        var user = dir.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(System.getProperty("user.name"));
        Files.getFileAttributeView(dir, AclFileAttributeView.class).setAcl(List.of(AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW).setPrincipal(user).setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT).build()));
    }

    /** Starts the server, after fetching it and making the database when that has not happened yet. Returns its URL. */
    String start() throws IOException, InterruptedException {
        var binaries = binaries();
        if (!Files.isDirectory(binaries)) download(binaries);
        if (!Files.isDirectory(dir.resolve("cluster"))) createCluster();
        var password = Files.readString(dir.resolve("password"));
        int port;
        synchronized (this) {
            if (stopped) throw new Main.Failure("Stopped before Postgres started.");
            halt(); // one that a killed blade run left behind
            try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                port = socket.getLocalPort();
            }
            run("pg_ctl", "start", "-D", "cluster", "-l", "log", "-o", "-p " + port, "-w");
        }
        return "jdbc:postgresql://127.0.0.1:" + port + "/postgres?user=blade&password=" + password;
    }

    synchronized void stop() throws IOException, InterruptedException {
        stopped = true;
        halt();
    }

    private void halt() throws IOException, InterruptedException {
        var pidFile = dir.resolve("cluster").resolve("postmaster.pid");
        if (!Files.exists(pidFile)) return;
        // The file names the server's process and, two lines on, the second it started. A process with that number
        // but another start is another program, which must not get our signal. Root in a container cannot ask more
        // about a process of nobody.
        if (isRunning(Files.readAllLines(pidFile))) {
            run("pg_ctl", "stop", "-D", "cluster", "-m", "fast", "-w");
        } else {
            Files.delete(pidFile);
        }
    }

    private static boolean isRunning(List<String> pidFile) {
        if (pidFile.size() < 3) return false; // a crash left it half written
        var started = Instant.ofEpochSecond(Long.parseLong(pidFile.get(2).strip()));
        return ProcessHandle.of(Long.parseLong(pidFile.getFirst().strip()))
                .flatMap(process -> process.info().startInstant())
                .filter(instant -> Duration.between(instant, started).abs().compareTo(Duration.ofSeconds(30)) < 0)
                .isPresent();
    }

    private Path binaries() {
        return home.resolve("postgres").resolve(VERSION);
    }

    private void download(Path binaries) throws IOException, InterruptedException {
        var artifact = "embedded-postgres-binaries-" + platform;
        var jar = URI.create(Download.central() + "/io/zonky/test/postgres/" + artifact + "/" + VERSION + "/" + artifact
                + "-" + VERSION + ".jar");
        IO.println("Downloading Postgres " + VERSION + " for " + platform + ", once, into " + binaries + " from " + jar);
        Download.install(jar, SHA256.get(platform), binaries, Download::postgresJar, OWN_POSTGRES);
    }

    /** Made next to its place and then renamed, so that a killed start leaves nothing half done. */
    private void createCluster() throws IOException, InterruptedException {
        var half = dir.resolve("cluster.new");
        if (Files.exists(half)) Project.delete(half);
        var password = dir.resolve("password");
        Files.deleteIfExists(password);
        if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
            Files.createFile(password, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        var random = new byte[24];
        new SecureRandom().nextBytes(random);
        Files.writeString(password, Base64.getUrlEncoder().encodeToString(random));
        if (root) giveToNobody(password);
        run("initdb", "-D", "cluster.new", "-U", "blade", "--pwfile=password", "--auth=scram-sha-256",
                "--encoding=UTF8", "--locale=" + locale());
        Files.writeString(half.resolve("postgresql.conf"), "\nlisten_addresses = '127.0.0.1'\nunix_socket_directories = ''\n",
                StandardOpenOption.APPEND);
        Files.move(half, dir.resolve("cluster"), StandardCopyOption.ATOMIC_MOVE);
    }

    /** Characters as letters, so that pg_trgm finds Chinese; C.UTF-8 is also what compose.yaml gives Postgres online. */
    private String locale() {
        // shortcut: en_US.UTF-8 and en-US on macOS and Windows are not tried on those systems yet; try them before calling them done.
        return platform.startsWith("darwin") ? "en_US.UTF-8" : platform.startsWith("windows") ? "en-US" : "C.UTF-8";
    }

    private void run(String tool, String... arguments) throws IOException, InterruptedException {
        var command = new ArrayList<String>();
        if (root) command.addAll(AS_NOBODY);
        command.add(binaries().resolve("bin").resolve(tool).toString());
        command.addAll(List.of(arguments));
        // To a file, not a pipe: on Windows the server would keep the pipe open.
        var output = dir.resolve("tools.log");
        var builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true)
                .redirectOutput(output.toFile());
        builder.environment().put("LC_ALL", "C");
        if (builder.start().waitFor() != 0) {
            var log = dir.resolve("log");
            var lines = Files.exists(log) ? Files.readAllLines(log) : List.<String>of();
            throw new Main.Failure("Postgres " + tool + " failed:\n" + Files.readString(output)
                    + String.join("\n", lines.subList(Math.max(0, lines.size() - 10), lines.size())) + "\n" + OWN_POSTGRES);
        }
    }

    /** Returns the JDBC URL of an already-running local Postgres in data, or empty if none is running. */
    static Optional<String> runningUrl(Path data) throws IOException, InterruptedException {
        var platform = platform();
        boolean root = platform.startsWith("linux") && (int) Files.getAttribute(Path.of("/proc/self"), "unix:uid") == 0;
        var home = root ? Path.of("/var/lib/blade") : Path.of(System.getProperty("user.home"), ".blade");
        data = data.toAbsolutePath().normalize();
        if (root) data = reachableByNobody(data, home);
        var pg = data.resolve("postgres");
        var pidFile = pg.resolve("cluster").resolve("postmaster.pid");
        var passwordFile = pg.resolve("password");
        if (!Files.isRegularFile(pidFile) || !Files.isRegularFile(passwordFile)) return Optional.empty();
        var lines = Files.readAllLines(pidFile);
        if (lines.size() < 4 || !isRunning(lines)) return Optional.empty();
        int port = Integer.parseInt(lines.get(3).strip());
        var password = Files.readString(passwordFile);
        return Optional.of("jdbc:postgresql://127.0.0.1:" + port + "/postgres?user=blade&password=" + password);
    }

    /** Converts postgres:// or postgresql:// URLs to jdbc:postgresql:// URLs. */
    static String jdbcUrl(String url) {
        if (url.startsWith("jdbc:postgresql:")) return url;
        try {
            var uri = URI.create(url);
            if (!Set.of("postgres", "postgresql").contains(String.valueOf(uri.getScheme())) || uri.getHost() == null) {
                throw new IllegalArgumentException();
            }
            var parameters = new ArrayList<String>();
            if (uri.getRawUserInfo() != null) {
                var user = uri.getRawUserInfo().split(":", 2);
                parameters.add("user=" + user[0]);
                if (user.length == 2) parameters.add("password=" + user[1]);
            }
            if (uri.getRawQuery() != null) {
                parameters.add(uri.getRawQuery().replace("channel_binding=", "channelBinding="));
            }
            return "jdbc:postgresql://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort())
                    + uri.getRawPath() + (parameters.isEmpty() ? "" : "?" + String.join("&", parameters));
        } catch (IllegalArgumentException e) {
            throw new Main.Failure("DATABASE_URL must look like postgres://user:password@host:5432/name");
        }
    }

    private static void giveToNobody(Path path) throws IOException {
        Files.setAttribute(path, "unix:uid", 65534);
        Files.setAttribute(path, "unix:gid", 65534);
    }
}
