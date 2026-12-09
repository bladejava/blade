package dev.bladejava.cli;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/**
 * The two scripts a project carries, ./blade and blade.cmd. Each names this version of Blade and the SHA-256 of this
 * jar, so it fetches exactly this Blade, with the Java written in it. They cannot be finished in the source: a jar
 * cannot hold its own SHA-256, so they are finished when written.
 */
final class Scripts {
    static final List<String> NAMES = List.of("blade", "blade.cmd");

    private Scripts() {}

    /** Writes both into dir. */
    static void write(Path dir) throws IOException {
        var jar = ownJar();
        var version = Scripts.class.getPackage().getImplementationVersion();
        if (version == null) throw new Main.Failure(jar + " does not say its version. Build it with Maven.");
        var sha256 = Download.sha256(jar);
        for (var name : NAMES) {
            String text;
            try (var in = Scripts.class.getResourceAsStream(name)) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            var file = Files.writeString(dir.resolve(name),
                    text.replace("@BLADE_VERSION@", version).replace("@BLADE_SHA256@", sha256));
            if (name.equals("blade") && file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
            }
        }
    }

    /** Copies the running blade-cli.jar into ~/.blade/blade/<version>/blade-cli.jar so ./blade works offline for source builds too. */
    static void cacheOwnJar() throws IOException {
        var jar = ownJar();
        var version = Scripts.class.getPackage().getImplementationVersion();
        if (version == null || version.isBlank()) return;
        var home = System.getProperty("user.home");
        if (home == null || home.isBlank()) return;
        var target = Path.of(home, ".blade", "blade", version, "blade-cli.jar");
        if (Files.isRegularFile(target) && Download.sha256(target).equals(Download.sha256(jar))) return;
        Files.createDirectories(target.getParent());
        var part = target.resolveSibling("blade-cli.jar.part-" + ProcessHandle.current().pid());
        Files.copy(jar, part, StandardCopyOption.REPLACE_EXISTING);
        try {
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static Path ownJar() {
        try {
            var path = Path.of(Scripts.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!Files.isRegularFile(path)) throw new Main.Failure("The scripts can only be written from blade-cli.jar.");
            return path;
        } catch (URISyntaxException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * For a build of Blade that is not released: java -cp blade-cli.jar dev.bladejava.cli.Scripts DIR writes scripts that fetch
     * this jar, from BLADE_DOWNLOAD.
     */
    static void main(String[] args) throws IOException {
        var dir = Path.of(args.length == 0 ? "." : args[0]);
        write(dir);
        IO.println("Wrote " + dir.resolve("blade") + " and blade.cmd for this blade-cli.jar.");
    }
}
