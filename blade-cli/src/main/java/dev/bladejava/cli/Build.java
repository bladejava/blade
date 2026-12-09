package dev.bladejava.cli;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.ProcessBuilder.Redirect;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/**
 * Builds a standalone runtime bundle in target/blade-build (with jlink, launch script, and best-effort AOT cache),
 * and with --file packs app/ and java/ into a single self-extracting executable.
 */
final class Build {
    private static final String COPY_DEPS_GOAL = "org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy-dependencies";
    private static final List<String> BASE_MODULES = List.of(
            "java.logging",
            "java.sql",
            "java.naming",
            "java.management",
            "java.security.sasl",
            "java.net.http",
            "jdk.httpserver",
            "jdk.crypto.ec",
            "jdk.unsupported",
            "jdk.zipfs"); // Blade looks for the actions in app.jar
    /** What these use is in BASE_MODULES. They name more, such as java.desktop, that Blade never calls. */
    private static final Pattern OWN_JARS = Pattern.compile(
            "(blade|postgresql|checker-qual|HikariCP|slf4j-api|slf4j-jdk14"
                    + "|jakarta\\.mail(-api)?|jakarta\\.activation(-api)?|angus-mail|angus-activation"
                    + "|oauth2-oidc-sdk|nimbus-jose-jwt|content-type|lang-tag|jcip-annotations"
                    + "|json-smart|accessors-smart|asm)-\\d.*");

    private Build() {}

    static void run(String[] args) throws IOException, InterruptedException {
        boolean singleFile = false;
        for (var arg : args) {
            if (arg.equals("--file")) singleFile = true;
            else throw new Main.Failure("Unknown option for blade build: " + arg + "\nUsage: blade build [--file]");
        }
        var project = new Project();
        var buildDir = Path.of("target", "blade-build");
        var appDir = buildDir.resolve("app");
        Project.delete(buildDir);
        Files.createDirectories(appDir);

        project.clean();
        packageMaven(appDir);
        var jars = collectJars(appDir);
        var depJars = jars.subList(1, jars.size());
        var mainClass = Project.findMainClass(Path.of("target", "classes"), depJars)
                .orElseThrow(() -> new Main.Failure("Could not determine main class for blade build."));

        writeClient(project);
        buildAndCopyWeb(appDir);
        var modules = detectModules(jars);
        jlink(modules, buildDir.resolve("java"));
        writeRunScript(buildDir, jars, mainClass);
        trainAot(buildDir, jars, mainClass);

        if (singleFile) {
            var outFile = packSelfExtracting(buildDir, project.artifactId(), jars, mainClass);
            long mb = Math.max(1, Files.size(outFile) / (1024 * 1024));
            IO.println("Built " + outFile + " (" + mb + " MB, " + Files.size(outFile) + " bytes)");
        } else {
            IO.println("Built " + buildDir + " (run with " + buildDir.resolve("run") + ")");
        }
    }

    /** Downloads what a build needs, from pom.xml and web/package-lock.json alone. A Dockerfile runs it before the code changes. */
    static void fetch() throws IOException, InterruptedException {
        new Project();
        var jars = Files.createTempDirectory("blade-fetch-");
        try {
            packageMaven(jars);
        } finally {
            Project.delete(jars);
            Project.delete(Path.of("target"));
        }
        if (Web.exists()) Web.install();
        IO.println("Everything for blade build is here.");
    }

    private static void packageMaven(Path appDir) throws IOException, InterruptedException {
        if (Maven.run("-q", "-Dmaven.compiler.parameters=true", "-DskipTests",
                "package", COPY_DEPS_GOAL,
                "-DincludeScope=runtime",
                "-DoutputDirectory=" + appDir.toAbsolutePath()) != 0) {
            throw new Main.Failure("Maven package failed.");
        }
        var packagedJar = findPackagedJar();
        Files.copy(packagedJar, appDir.resolve("app.jar"), StandardCopyOption.REPLACE_EXISTING);
    }

    private static Path findPackagedJar() throws IOException {
        var target = Path.of("target");
        if (!Files.isDirectory(target)) throw new Main.Failure("target/ was not created by Maven.");
        try (var files = Files.list(target)) {
            return files.filter(Files::isRegularFile)
                    .filter(p -> {
                        var name = p.getFileName().toString();
                        return name.endsWith(".jar")
                                && !name.startsWith("original-")
                                && !name.endsWith("-sources.jar")
                                && !name.endsWith("-javadoc.jar")
                                && !name.endsWith("-tests.jar");
                    })
                    .sorted(Comparator.comparing(Path::toString))
                    .findFirst()
                    .orElseThrow(() -> new Main.Failure("No built JAR found in target/."));
        }
    }

    /** Returns app.jar first (Blade's Program.find expects the app jar first), followed by dependency jars. */
    private static List<Path> collectJars(Path appDir) throws IOException {
        var result = new ArrayList<Path>();
        var appJar = appDir.resolve("app.jar");
        result.add(appJar);
        try (var files = Files.list(appDir)) {
            files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".jar") && !p.equals(appJar))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(result::add);
        }
        return result;
    }

    /** The page is built against the Java methods as they are now, as in blade check. */
    private static void writeClient(Project project) throws IOException, InterruptedException {
        if (!Web.exists()) return;
        var compiled = project.compileChanges().orElseThrow(() -> new Main.Failure("Maven compile failed."));
        try {
            if (!Client.sync(compiled)) throw new Main.Failure("blade.ts could not be written. The reason is above.");
        } finally {
            compiled.delete();
        }
    }

    private static void buildAndCopyWeb(Path appDir) throws IOException, InterruptedException {
        if (Web.exists()) {
            Web.install();
            if (Web.hasScript("build") && Web.npm("run", "build") != 0) {
                throw new Main.Failure("npm run build failed in web/. The reason is above.");
            }
        }
        if (Files.isDirectory(Web.DIST)) Project.copyTree(Web.DIST, appDir.resolve("web").resolve("dist"));
    }

    static String findExecutable(String name) {
        var os = System.getProperty("os.name");
        var candidates = os.startsWith("Windows") ? List.of(name + ".cmd", name + ".exe", name) : List.of(name);
        var pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isBlank()) return null;
        for (var entry : pathEnv.split(java.io.File.pathSeparator)) {
            if (entry.isBlank()) continue;
            for (var candidate : candidates) {
                var file = Path.of(entry, candidate);
                if (Files.isRegularFile(file) && Files.isExecutable(file)) return file.toString();
            }
        }
        return null;
    }

    static Set<String> detectModules(List<Path> jars) throws IOException, InterruptedException {
        var modules = new TreeSet<>(BASE_MODULES);
        var jdeps = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "jdeps.exe" : "jdeps");
        if (!Files.isExecutable(jdeps) || jars.isEmpty()) return modules;

        var command = new ArrayList<String>();
        command.add(jdeps.toString());
        command.add("--ignore-missing-deps");
        command.add("--multi-release");
        command.add("27");
        command.add("--module-path");
        command.add(jars.getFirst().toAbsolutePath().getParent().toString());
        command.add("--print-module-deps");
        boolean hasTargets = false;
        for (var jar : jars) {
            if (!OWN_JARS.matcher(jar.getFileName().toString()).matches()) {
                command.add(jar.toAbsolutePath().toString());
                hasTargets = true;
            }
        }
        if (!hasTargets) return modules;

        var process = new ProcessBuilder(command).redirectError(Redirect.PIPE).start();
        var stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        process.getErrorStream().readAllBytes();
        if (process.waitFor() != 0) {
            modules.add("java.se"); // a library jdeps cannot read: a larger Java is better than a class that is missing online
            return modules;
        }
        for (var name : stdout.split("[,\\s]+")) {
            if (name.matches("(java|jdk)\\.[a-z0-9_.]*")) modules.add(name);
        }
        return modules;
    }

    private static void jlink(Set<String> modules, Path output) throws IOException, InterruptedException {
        var jlinkBin = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "jlink.exe" : "jlink");
        var command = new ArrayList<String>();
        command.add(jlinkBin.toString());
        var jmods = Path.of(System.getProperty("java.home"), "jmods");
        if (Files.isDirectory(jmods)) {
            command.add("--module-path");
            command.add(jmods.toString());
        }
        command.add("--add-modules");
        command.add(String.join(",", modules));
        command.add("--strip-java-debug-attributes");
        command.add("--no-header-files");
        command.add("--no-man-pages");
        command.add("--compress");
        command.add("zip-0");
        command.add("--output");
        command.add(output.toString());

        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var log = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new Main.Failure("jlink failed:\n" + log);
        }
    }

    private static void writeRunScript(Path buildDir, List<Path> jars, String mainClass) throws IOException {
        var cp = classpathExpression("$D", jars);
        var script = """
                #!/bin/sh
                set -e
                D=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
                A=""
                if [ -f "$D/app.aot" ]; then A="-XX:AOTCache=$D/app.aot"; elif [ -n "${TRAIN:-}" ]; then A="-XX:AOTCacheOutput=$D/app.aot"; fi
                exec "$D/java/bin/java" ${A:+"$A"} -XX:+UseSerialGC -Xmx${HEAP:-128m} -cp "%s" %s "$@"
                """.formatted(cp, mainClass);
        var runFile = Files.writeString(buildDir.resolve("run"), script, StandardCharsets.UTF_8);
        makeExecutable(runFile);
    }

    private static String classpathExpression(String prefix, List<Path> jars) {
        var parts = new ArrayList<String>(jars.size());
        for (var jar : jars) {
            parts.add(prefix + "/app/" + jar.getFileName());
        }
        return String.join(":", parts);
    }

    private static void trainAot(Path buildDir, List<Path> jars, String mainClass) {
        var aot = buildDir.resolve("app.aot");
        var aotConfig = buildDir.resolve("app.aot.config");
        Path trainLog = null;
        try {
            trainLog = Files.createTempFile("blade-aot-", ".log");
            int port = freePort();
            var cp = new ArrayList<String>();
            for (var jar : jars) cp.add("app/" + jar.getFileName());
            var javaExe = buildDir.toAbsolutePath().resolve("java").resolve("bin")
                    .resolve(System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
            var builder = new ProcessBuilder(
                    javaExe.toString(),
                    "-XX:AOTCacheOutput=app.aot",
                    "-XX:+UseSerialGC",
                    "-Xmx128m",
                    "-Dblade.dev=true", // in a container it would ask for BLADE_URL
                    "-cp", String.join(java.io.File.pathSeparator, cp),
                    mainClass)
                    .directory(buildDir.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(trainLog.toFile());
            builder.environment().put("PORT", String.valueOf(port));
            var process = builder.start();
            boolean trained = awaitAndStopForTraining(process, port);
            if (!trained || !Files.isRegularFile(aot) || Files.size(aot) == 0) {
                Files.deleteIfExists(aot);
                var details = Files.readString(trainLog).strip();
                var summary = details.isEmpty() ? "" : ": " + details.lines().findFirst().orElse("");
                IO.println("AOT training skipped" + summary + "; runtime training via TRAIN=1 remains available.");
            }
        } catch (Exception e) {
            try {
                Files.deleteIfExists(aot);
            } catch (IOException ignored) {
                // Best effort cleanup.
            }
            IO.println("AOT training skipped (" + e.getMessage() + "); runtime training via TRAIN=1 remains available.");
        } finally {
            try {
                Files.deleteIfExists(aotConfig);
                Project.delete(buildDir.resolve("data")); // the secrets it made must not be shipped
                if (trainLog != null) Files.deleteIfExists(trainLog);
            } catch (IOException ignored) {
                // Best effort cleanup.
            }
        }
    }

    private static boolean awaitAndStopForTraining(Process process, int port) throws InterruptedException {
        var deadline = Instant.now().plus(Duration.ofSeconds(10));
        while (Instant.now().isBefore(deadline)) {
            if (!process.isAlive()) {
                return process.exitValue() == 0;
            }
            if (isListening(port)) {
                warmUpHttp(port);
                process.destroy();
                if (!process.waitFor(10, TimeUnit.SECONDS)) {
                    process.destroyForcibly().waitFor();
                    return false;
                }
                return true;
            }
            Thread.sleep(25);
        }
        process.destroyForcibly().waitFor();
        return false;
    }

    private static void warmUpHttp(int port) {
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            for (var path : List.of("/health", "/")) {
                var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(2)).GET().build();
                client.send(req, BodyHandlers.discarding());
            }
        } catch (Exception ignored) {
            // App may only serve specific endpoints; socket bind alone already warmed HTTP server.
        }
    }

    private static boolean isListening(int port) {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), port), 100);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static int freePort() throws IOException {
        try (var socket = new ServerSocket(0, 1, InetAddress.ofLiteral("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    private static Path packSelfExtracting(Path buildDir, String artifactId, List<Path> jars, String mainClass)
            throws IOException {
        var tgz = Files.createTempFile("blade-pack-", ".tar.gz");
        try {
            try (var out = new BestGzipOutputStream(Files.newOutputStream(tgz))) {
                writeTarDirectory(buildDir, buildDir.resolve("app"), out);
                writeTarDirectory(buildDir, buildDir.resolve("java"), out);
                out.write(new byte[1024]); // tar end-of-archive two 512-byte zero blocks
            }
            var id = sha256Hex(tgz).substring(0, 16);
            var name = Set.of("app", "java", "run", "app.aot").contains(artifactId) ? artifactId + "-bin" : artifactId;
            var outFile = buildDir.resolve(name);
            var cp = classpathExpression("$D", jars);
            var header = ("#!/bin/sh\n"
                    + "set -e\n"
                    + "D=\"${BLADE_HOME:-$HOME/.cache/blade}/" + id + "\"\n"
                    + "if [ ! -d \"$D\" ]; then mkdir -p \"$D.$$\"; tail -n +8 \"$0\" | tar -xzf - -C \"$D.$$\"; mv \"$D.$$\" \"$D\" 2>/dev/null || rm -rf \"$D.$$\"; fi\n"
                    + "if [ -f \"$D/app.aot\" ]; then A=\"-XX:AOTCache=$D/app.aot\"; elif [ -n \"${TRAIN:-}\" ]; then A=\"-XX:AOTCacheOutput=$D/app.aot\"; fi\n"
                    + "exec \"$D/java/bin/java\" ${A:+\"$A\"} -XX:+UseSerialGC -Xmx${HEAP:-128m} -cp \"" + cp + "\" " + mainClass + " \"$@\"\n"
                    + "#\n").getBytes(StandardCharsets.UTF_8);
            try (var out = Files.newOutputStream(outFile)) {
                out.write(header);
                Files.copy(tgz, out);
            }
            makeExecutable(outFile);
            return outFile;
        } finally {
            Files.deleteIfExists(tgz);
        }
    }

    private static void writeTarDirectory(Path root, Path dir, OutputStream out) throws IOException {
        List<Path> entries;
        try (var stream = Files.walk(dir)) {
            entries = stream.sorted(Comparator.comparing(Path::toString)).toList();
        }
        for (var path : entries) {
            var rel = root.relativize(path).toString().replace('\\', '/');
            if (Files.isSymbolicLink(path)) {
                var target = Files.readSymbolicLink(path).toString().replace('\\', '/');
                writeTarHeader(out, rel, 0777, 0L, (byte) '2', target);
            } else if (Files.isDirectory(path)) {
                writeTarHeader(out, rel.endsWith("/") ? rel : rel + "/", 0755, 0L, (byte) '5', "");
            } else if (Files.isRegularFile(path)) {
                long size = Files.size(path);
                int mode = isExecutableForArchive(path) ? 0755 : 0644;
                writeTarHeader(out, rel, mode, size, (byte) '0', "");
                Files.copy(path, out);
                int pad = (int) ((512 - (size % 512)) % 512);
                if (pad > 0) out.write(new byte[pad]);
            }
        }
    }

    private static boolean isExecutableForArchive(Path path) {
        if (Files.isExecutable(path)) return true;
        var name = path.getFileName().toString();
        var parent = path.getParent() == null ? "" : path.getParent().getFileName().toString();
        return parent.equals("bin") || name.equals("jspawnhelper") || name.endsWith(".so");
    }

    private static void writeTarHeader(OutputStream out, String fullName, int mode, long size, byte type, String linkName)
            throws IOException {
        String name = fullName;
        String prefix = "";
        var nameBytes = fullName.getBytes(StandardCharsets.UTF_8);
        if (nameBytes.length > 100) {
            int split = fullName.lastIndexOf('/');
            while (split > 0) {
                var p = fullName.substring(0, split);
                var n = fullName.substring(split + 1);
                if (p.getBytes(StandardCharsets.UTF_8).length <= 155
                        && n.getBytes(StandardCharsets.UTF_8).length <= 100) {
                    prefix = p;
                    name = n;
                    break;
                }
                split = fullName.lastIndexOf('/', split - 1);
            }
            if (prefix.isEmpty()) throw new IOException("Path too long for tar header: " + fullName);
        }
        var header = new byte[512];
        putString(header, 0, 100, name);
        putOctal(header, 100, 8, mode);
        putOctal(header, 108, 8, 0);
        putOctal(header, 116, 8, 0);
        putOctal(header, 124, 12, size);
        putOctal(header, 136, 12, 0); // deterministic mtime
        Arrays.fill(header, 148, 156, (byte) ' ');
        header[156] = type;
        putString(header, 157, 100, linkName);
        putString(header, 257, 6, "ustar");
        header[263] = '0';
        header[264] = '0';
        putString(header, 345, 155, prefix);
        int checksum = 0;
        for (byte b : header) checksum += (b & 0xFF);
        putOctal(header, 148, 7, checksum);
        header[155] = ' ';
        out.write(header);
    }

    private static void putString(byte[] buf, int offset, int len, String value) {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(bytes, 0, buf, offset, Math.min(bytes.length, len));
    }

    private static void putOctal(byte[] buf, int offset, int len, long value) {
        var octal = Long.toOctalString(value);
        int digits = len - 1;
        Arrays.fill(buf, offset, offset + digits, (byte) '0');
        var bytes = octal.getBytes(StandardCharsets.US_ASCII);
        int start = Math.max(0, bytes.length - digits);
        int copyLen = Math.min(bytes.length, digits);
        System.arraycopy(bytes, start, buf, offset + digits - copyLen, copyLen);
        buf[offset + digits] = 0;
    }

    private static String sha256Hex(Path file) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) digest.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("Every JDK has SHA-256", e);
        }
    }

    private static void makeExecutable(Path file) throws IOException {
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    private static final class BestGzipOutputStream extends GZIPOutputStream {
        BestGzipOutputStream(OutputStream out) throws IOException {
            super(out);
            def.setLevel(Deflater.BEST_COMPRESSION);
        }
    }
}
