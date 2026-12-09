package dev.bladejava.cli;

import java.io.File;
import java.io.IOException;
import java.lang.ProcessBuilder.Redirect;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The page in web/: the Node that builds it, its packages and its builds. A Node on the PATH is used when it is new
 * enough; otherwise Blade brings its own into ~/.blade. Online there is no Node.
 */
final class Web {
    static final String NODE_VERSION = "24.23.0";
    private static final int OLDEST_NODE = 24;

    /** Of the archives with this version on nodejs.org. */
    private static final Map<String, String> SHA256 = Map.of(
            "linux-x64.tar.xz", "2fc22187ff0f84142061112bb34fa8e1f5161172f0735b8aa98ba45917fa2369",
            "linux-arm64.tar.xz", "2887a787e600588c0bac69748f8544b5627aff1e6957634225e6f59940297d7b",
            "darwin-arm64.tar.xz", "4826b81554389e505b393282725544a0dbf3604701d6a1f3701810632200c017",
            "win-x64.zip", "7f8cb5585b380e593928948c25f94dedea987f5f5a8d51fbbf3b2a1511cc8772");

    static final Path DIR = Path.of("web");
    static final Path DIST = DIR.resolve("dist");
    private static final Path PACKAGE = DIR.resolve("package.json");

    /** Builds again after each change, and ends when blade does, also when that is killed: its input closes. */
    private static final String WATCH = """
            process.stdin.resume().on("end", () => process.exit());
            const { build } = await import("vite");
            await build({ mode: "development", logLevel: "warn", build: { watch: {} } });
            """;

    /** How to start node and npm. */
    private record Node(String node, List<String> npm, Path bin) {}

    private Web() {}

    static boolean exists() {
        return Files.isRegularFile(PACKAGE);
    }

    static boolean hasScript(String name) throws IOException {
        return Files.readString(PACKAGE).contains("\"" + name + "\":");
    }

    /** Brings the packages of package-lock.json, when they are not there or the lock file changed since. */
    static void install() throws IOException, InterruptedException {
        var lock = DIR.resolve("package-lock.json");
        var installed = DIR.resolve("node_modules").resolve(".package-lock.json");
        boolean locked = Files.isRegularFile(lock);
        if (!locked && !Files.readString(PACKAGE).contains("ependencies\"")) return;
        if (Files.isRegularFile(installed)
                && (!locked || Files.getLastModifiedTime(installed).compareTo(Files.getLastModifiedTime(lock)) >= 0)) return;
        IO.println("Installing the packages of web/");
        if (npm(locked ? "ci" : "install", "--no-audit", "--no-fund", "--loglevel=error",
                "--fetch-timeout=60000", "--fetch-retries=4") != 0) {
            throw new Main.Failure("npm could not install the packages of web/. The reason is above. "
                    + "Behind a proxy, set HTTPS_PROXY; for a mirror, set npm_config_registry.");
        }
        if (locked && Files.isRegularFile(installed)) {
            Files.setLastModifiedTime(installed, FileTime.from(Instant.now()));
        }
    }

    /** Runs npm in web/ and returns its exit code. */
    static int npm(String... arguments) throws IOException, InterruptedException {
        if (!exists()) throw new Main.Failure("There is no web/package.json here.");
        var node = node();
        var command = new ArrayList<>(node.npm);
        command.addAll(List.of(arguments));
        return builder(node, command).inheritIO().start().waitFor();
    }

    /** Keeps web/dist up to date until blade ends. */
    static Process watch() throws IOException, InterruptedException {
        var node = node();
        var builder = builder(node, List.of(node.node, "--input-type=module", "--eval", WATCH))
                .redirectOutput(Redirect.INHERIT).redirectError(Redirect.INHERIT);
        builder.environment().put("NODE_ENV", "development");
        return builder.start();
    }

    private static ProcessBuilder builder(Node node, List<String> command) {
        var builder = new ProcessBuilder(command).directory(DIR.toFile());
        // Windows calls it Path. What npm starts must find the same node.
        builder.environment().merge(pathName(builder.environment()), node.bin.toString(),
                (path, bin) -> bin + File.pathSeparator + path);
        return builder;
    }

    private static String pathName(Map<String, String> environment) {
        return environment.keySet().stream().filter(name -> name.equalsIgnoreCase("PATH")).findFirst().orElse("PATH");
    }

    private static Node node() throws IOException, InterruptedException {
        var node = Build.findExecutable("node");
        var npm = Build.findExecutable("npm");
        if (node != null && npm != null && major(node) >= OLDEST_NODE) return new Node(node, List.of(npm), Path.of(node).getParent());
        return own();
    }

    private static int major(String node) throws InterruptedException {
        try {
            var process = new ProcessBuilder(node, "--version").redirectError(Redirect.DISCARD).start();
            var version = new String(process.getInputStream().readAllBytes()).strip();
            return process.waitFor() == 0 && version.matches("v\\d+\\..*") ? Integer.parseInt(version.substring(1, version.indexOf('.'))) : 0;
        } catch (IOException e) {
            return 0; // it cannot run here
        }
    }

    /** ~/.blade/node/24.23.0, fetched the first time from nodejs.org, or from BLADE_DOWNLOAD like Blade's Java. */
    private static Node own() throws IOException, InterruptedException {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        var home = Path.of(System.getProperty("user.home"), ".blade", "node", NODE_VERSION);
        if (!Files.isDirectory(home)) {
            var platform = (windows ? "win" : System.getProperty("os.name").startsWith("Mac") ? "darwin" : "linux")
                    + (System.getProperty("os.arch").equals("aarch64") ? "-arm64" : "-x64") + (windows ? ".zip" : ".tar.xz");
            var sha256 = SHA256.get(platform);
            var otherwise = "Or install Node " + OLDEST_NODE + " or newer yourself.";
            if (sha256 == null) throw new Main.Failure("Blade has no Node for " + platform + ". " + otherwise);
            var from = URI.create(Download.from("https://nodejs.org/dist/v" + NODE_VERSION) + "/node-v" + NODE_VERSION + "-" + platform);
            IO.println("Downloading Node " + NODE_VERSION + ", once, into " + home + " from " + from);
            Download.install(from, sha256, home, windows ? Download::zipWithTop : Download::tarXzWithTop, otherwise);
        }
        var bin = windows ? home : home.resolve("bin");
        var node = bin.resolve(windows ? "node.exe" : "node").toString();
        var modules = windows ? home.resolve("node_modules") : home.resolve("lib").resolve("node_modules");
        return new Node(node, List.of(node, modules.resolve("npm").resolve("bin").resolve("npm-cli.js").toString()), bin);
    }
}
