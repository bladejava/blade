package dev.bladejava.cli;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Authenticator;
import java.net.PasswordAuthentication;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.zip.ZipInputStream;
import org.tukaani.xz.XZInputStream;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * Fetches a file whose SHA-256 is written in the source, and unpacks it into its directory, all or nothing. What comes
 * from Maven Central may come from BLADE_MIRROR instead: the SHA-256 checks it all the same.
 */
final class Download {
    private Download() {}

    /** Unpacks what was fetched into a new, empty directory. */
    interface Unpack {
        void into(Path file, Path dir) throws IOException;
    }

    private static final String CENTRAL = "https://repo1.maven.org/maven2";
    private static final String CENTRAL_FALLBACK = "https://maven-central.storage-download.googleapis.com/maven2";
    private static final String USER_AGENT = "blade-cli/3.0";

    /** Maven Central, or the mirror of it in BLADE_MIRROR: an address, or a directory on this computer. */
    static String central() {
        return given("BLADE_MIRROR", CENTRAL);
    }

    /** Where ./blade gets Blade and its Java when BLADE_DOWNLOAD is set; otherwise the usual address. */
    static String from(String usual) {
        return given("BLADE_DOWNLOAD", usual);
    }

    private static String given(String variable, String usual) {
        var mirror = System.getenv(variable);
        if (mirror == null || mirror.isBlank()) return usual;
        mirror = mirror.strip();
        if (!mirror.matches("(?i)[a-z][a-z0-9+.-]+://.*")) mirror = Path.of(mirror).toAbsolutePath().toUri().toString();
        return mirror.replaceAll("/+$", "");
    }

    /**
     * Makes target, which must not exist yet. A run that is cut off leaves nothing half done, so the next one starts
     * again. {@code otherwise} ends the message when the download fails.
     */
    static void install(URI from, String sha256, Path target, Unpack unpack, String otherwise)
            throws IOException, InterruptedException {
        createShared(target.getParent());
        var temporary = Files.createTempDirectory(target.getParent(), ".download-");
        try {
            var file = fetch(from, temporary.resolve("download"), otherwise);
            if (!sha256(file).equals(sha256)) {
                throw new Main.Failure("What came from " + from + " does not match its SHA-256. Nothing was installed.\n"
                        + "Run the command again. If it happens again, something between here and there changes it; "
                        + "set BLADE_MIRROR to a mirror of Maven Central you trust.");
            }
            var unpacked = Files.createDirectory(temporary.resolve("unpacked"));
            share(unpacked, true);
            unpack.into(file, unpacked);
            try {
                Files.move(unpacked, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (FileSystemException e) {
                if (!Files.isDirectory(target)) throw e; // else another blade run was first
            }
        } finally {
            Project.delete(temporary);
        }
    }

    private static Path fetch(URI from, Path to, String otherwise) throws IOException, InterruptedException {
        if (from.getScheme().equals("file")) {
            try {
                return Files.copy(Path.of(from), to);
            } catch (IOException e) {
                throw new Main.Failure("Could not read " + URLDecoder.decode(from.getPath(), StandardCharsets.UTF_8) + ": " + e
                        + "\nSet BLADE_MIRROR to a directory or address that has it. " + otherwise);
            }
        }
        var proxies = Proxies.ofEnvironment();
        var proxy = proxies.forUri(from);
        var builder = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).proxy(proxies.selector())
                .connectTimeout(Duration.ofSeconds(20)).version(HttpClient.Version.HTTP_1_1);
        proxy.filter(uri -> uri.getUserInfo() != null).ifPresent(uri -> builder.authenticator(new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                if (getRequestorType() != RequestorType.PROXY) return null;
                var user = uri.getUserInfo().split(":", 2);
                return new PasswordAuthentication(user[0], (user.length == 2 ? user[1] : "").toCharArray());
            }
        }));
        try (var client = builder.build()) {
            try {
                download(client, from, to);
            } catch (IOException first) {
                var fallback = fallbackOf(from);
                if (fallback == null) throw first;
                Files.deleteIfExists(to);
                IO.println("Maven Central returned an error (" + first.getMessage() + "). Falling back to mirror.");
                download(client, fallback, to);
            }
            return to;
        } catch (IOException e) {
            var through = proxy.map(uri -> " through the proxy " + uri.getHost() + ":" + Proxies.port(uri) + " of "
                    + Proxies.variable(from)).orElse("");
            throw new Main.Failure("Could not download " + from + through + ": " + e + "\nBehind a proxy, set "
                    + Proxies.variable(from) + ", and NO_PROXY for the hosts to reach directly. Without a network, set "
                    + "BLADE_MIRROR to a mirror of Maven Central you can reach. " + otherwise);
        }
    }

    private static URI fallbackOf(URI from) {
        var text = from.toString();
        if (text.startsWith(CENTRAL + "/")) return URI.create(CENTRAL_FALLBACK + text.substring(CENTRAL.length()));
        return null;
    }

    /**
     * A connection that slows down to nothing is given up and the file goes on where it stopped, so a bad network costs
     * time and not the download. Each try may take twice as long, for servers that cannot go on in the middle.
     */
    private static void download(HttpClient client, URI from, Path to) throws IOException, InterruptedException {
        var time = Duration.ofSeconds(30);
        for (int idle = 0; ; time = time.multipliedBy(2)) {
            long had = Files.exists(to) ? Files.size(to) : 0;
            var request = HttpRequest.newBuilder(from).timeout(time).header("User-Agent", USER_AGENT);
            if (had > 0) request.header("Range", "bytes=" + had + "-");
            try {
                int status = client.send(request.build(), answer -> switch (answer.statusCode()) {
                    case 200 -> BodySubscribers.ofFile(to, CREATE, WRITE, TRUNCATE_EXISTING);
                    case 206 -> BodySubscribers.ofFile(to, WRITE, APPEND);
                    default -> BodySubscribers.mapping(BodySubscribers.discarding(), ignored -> to);
                }).statusCode();
                if (status == 200 || status == 206 || status == 416 && had > 0) return; // 416: it was whole already
                if ((status == 429 || status == 502 || status == 503 || status == 504) && idle < 2) {
                    idle++;
                    Thread.sleep(1000L * idle);
                    continue;
                }
                throw new Refused("the answer was " + status);
            } catch (Refused e) {
                throw e;
            } catch (IOException e) {
                long has = Files.exists(to) ? Files.size(to) : 0;
                idle = has > had ? 0 : idle + 1;
                if (idle == 3) throw e;
                IO.println("The connection to " + from.getHost() + " stopped after " + has / 1024 + " KB. Going on.");
            }
        }
    }

    private static final class Refused extends IOException {
        Refused(String message) {
            super(message);
        }
    }

    static String sha256(Path file) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = new DigestInputStream(Files.newInputStream(file), digest)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("Every JDK has SHA-256", e);
        }
    }

    /** A jar of Postgres binaries, which holds them as one .txz. */
    static void postgresJar(Path jar, Path into) throws IOException {
        try (var zip = new ZipInputStream(Files.newInputStream(jar))) {
            var entry = zip.getNextEntry();
            while (!entry.getName().endsWith(".txz")) entry = zip.getNextEntry();
            untar(new XZInputStream(new BufferedInputStream(zip)), into, false);
        }
    }

    /** A .tar.xz with one directory at the top, such as Node's, without that directory. */
    static void tarXzWithTop(Path file, Path into) throws IOException {
        try (var in = new XZInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            untar(in, into, true);
        }
    }

    /** A zip with one directory at the top, such as Maven's, without that directory. */
    static void zipWithTop(Path file, Path into) throws IOException {
        try (var zip = new ZipInputStream(Files.newInputStream(file))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                var name = entry.getName().replaceFirst("^[^/]*/?", "");
                if (name.isEmpty()) continue;
                var path = inside(into, name);
                if (entry.isDirectory()) {
                    createShared(path);
                } else {
                    createShared(path.getParent());
                    Files.copy(zip, path);
                    share(path, false);
                }
            }
        }
    }

    /** Enough of tar for these archives: GNU headers, directories, files and symbolic links. */
    private static void untar(InputStream tar, Path into, boolean withTop) throws IOException {
        var header = new byte[512];
        String longName = null;
        while (tar.readNBytes(header, 0, header.length) == header.length && header[0] != 0) {
            int size = Integer.parseInt(text(header, 124, 12).strip(), 8);
            int padding = (512 - size % 512) % 512;
            if (header[156] == 'L') { // the name of the next entry, when it has more than 100 characters
                longName = text(tar.readNBytes(size), 0, size);
                tar.skipNBytes(padding);
                continue;
            }
            var name = longName == null ? text(header, 0, 100) : longName;
            longName = null;
            var path = inside(into, withTop ? name.replaceFirst("^[^/]*/?", "") : name);
            createShared(path.getParent()); // an archive may list a file before its directory
            switch (header[156]) {
                case '5' -> createShared(path);
                case '2' -> Files.createSymbolicLink(path, Path.of(text(header, 157, 100)));
                case '0' -> {
                    try (var out = Files.newOutputStream(path)) {
                        copy(tar, size, out);
                    }
                    share(path, (Integer.parseInt(text(header, 100, 8).strip(), 8) & 0100) != 0);
                }
                default -> throw new IOException("Unexpected entry in the archive: " + path);
            }
            tar.skipNBytes(padding);
        }
    }

    private static void copy(InputStream in, int size, OutputStream out) throws IOException {
        var buffer = new byte[1 << 16];
        for (int left = size; left > 0; ) {
            int read = in.read(buffer, 0, Math.min(buffer.length, left));
            if (read < 0) throw new IOException("The archive ends in the middle of a file.");
            out.write(buffer, 0, read);
            left -= read;
        }
    }

    private static Path inside(Path dir, String name) throws IOException {
        var path = dir.resolve(name).normalize();
        if (!path.startsWith(dir)) throw new IOException("The archive names a file outside its directory: " + name);
        return path;
    }

    private static String text(byte[] header, int from, int length) {
        int end = from;
        while (end < from + length && header[end] != 0) end++;
        return new String(header, from, end - from, StandardCharsets.UTF_8);
    }

    static void createShared(Path dir) throws IOException {
        if (Files.isDirectory(dir)) return;
        createShared(dir.getParent());
        Files.createDirectory(dir);
        share(dir, true);
    }

    /** Readable by every user whatever the umask is: when blade runs as root, Postgres runs as someone else. */
    private static void share(Path path, boolean executable) throws IOException {
        if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(executable ? "rwxr-xr-x" : "rw-r--r--"));
        }
    }
}
