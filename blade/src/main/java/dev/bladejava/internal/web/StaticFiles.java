package dev.bladejava.internal.web;

import dev.bladejava.Blade;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Serves built frontend assets from {@code web/dist} (or {@code -Dblade.web} or classpath {@code /web/})
 * with clean extensionless URLs, SPA fallback, and path-traversal protection.
 */
public final class StaticFiles {
    private static final Map<String, String> MIME = mimeTypes();

    /** Set by blade run: the open page loads again when it was built again. Its HTML names its files by their content. */
    private static final boolean DEV = Boolean.getBoolean("blade.dev");
    private static final String RELOAD = resource("reload.html");
    private static final byte[] BUILDING = resource("building.html").getBytes(StandardCharsets.UTF_8);

    private final Path directory;
    private final ClassLoader resources;

    private StaticFiles(Path directory, ClassLoader resources) {
        this.directory = directory;
        this.resources = resources;
    }

    public static Optional<StaticFiles> find(Set<Path> places) {
        var configured = System.getProperty("blade.web");
        if (configured != null && !configured.isBlank()) {
            var dir = Path.of(configured).toAbsolutePath().normalize();
            if (Files.isDirectory(dir)) return Optional.of(new StaticFiles(realOrSame(dir), null));
        }
        var localDist = Path.of("web", "dist").toAbsolutePath().normalize();
        if (Files.isDirectory(localDist)) return Optional.of(new StaticFiles(realOrSame(localDist), null));
        for (var place : places) {
            var parent = place.getParent();
            if (Files.isRegularFile(place) && parent != null) {
                var besideJar = parent.resolve("web").resolve("dist").normalize();
                if (Files.isDirectory(besideJar)) return Optional.of(new StaticFiles(realOrSame(besideJar), null));
            }
            var insidePlace = place.resolve("web").normalize();
            if (Files.isDirectory(insidePlace)) return Optional.of(new StaticFiles(realOrSame(insidePlace), null));
        }
        var loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) loader = StaticFiles.class.getClassLoader();
        if (loader.getResource("web/index.html") != null || loader.getResource("web/_fallback.html") != null) {
            return Optional.of(new StaticFiles(null, loader));
        }
        return Optional.empty();
    }

    public Optional<Http.Reply> serve(String rawPath) throws IOException {
        if (rawPath.contains("\\") || rawPath.contains("\0")) return Optional.empty();
        String decoded;
        try {
            decoded = URLDecoder.decode(rawPath, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (decoded.contains("\\") || decoded.contains("\0")) return Optional.empty();

        var relative = decoded.startsWith("/") ? decoded.substring(1) : decoded;
        if (!relative.isEmpty()) {
            for (var segment : relative.split("/", -1)) {
                if (segment.equals(".") || segment.equals("..")) return Optional.empty();
            }
        }

        for (var candidate : candidates(relative)) {
            var reply = readCandidate(candidate);
            if (reply.isPresent()) return reply;
        }
        if (DEV && !relative.substring(relative.lastIndexOf('/') + 1).contains(".")) {
            return Optional.of(reply("building.html", BUILDING));
        }
        return Optional.empty();
    }

    private static List<String> candidates(String relative) {
        if (relative.isEmpty()) return List.of("index.html", "_fallback.html");
        int slash = relative.lastIndexOf('/');
        var lastSegment = slash >= 0 ? relative.substring(slash + 1) : relative;
        boolean hasExtension = lastSegment.contains(".");
        if (hasExtension) return List.of(relative);
        var clean = relative.endsWith("/") ? relative.substring(0, relative.length() - 1) : relative;
        if (clean.isEmpty()) return List.of("index.html", "_fallback.html");
        return List.of(clean, clean + ".html", clean + "/index.html", "_fallback.html", "index.html");
    }

    private Optional<Http.Reply> readCandidate(String relative) throws IOException {
        if (directory != null) {
            var resolved = directory.resolve(relative).normalize();
            if (!resolved.startsWith(directory) || !Files.isRegularFile(resolved)) return Optional.empty();
            var real = resolved.toRealPath();
            if (!real.startsWith(directory)) return Optional.empty();
            return Optional.of(reply(relative, Files.readAllBytes(real)));
        }
        if (directory == null && !relative.contains(".")) return Optional.empty();
        try (var in = resources.getResourceAsStream("web/" + relative)) {
            if (in == null) return Optional.empty();
            return Optional.of(reply(relative, in.readAllBytes()));
        }
    }

    private static Http.Reply reply(String relative, byte[] bytes) {
        var contentType = contentType(relative);
        if (DEV && contentType.startsWith("text/html")) {
            bytes = (new String(bytes, StandardCharsets.UTF_8) + RELOAD).getBytes(StandardCharsets.UTF_8);
        }
        var cacheControl = relative.startsWith("assets/") ? "public, max-age=31536000, immutable" : "no-cache";
        return new Http.Reply(200, contentType, bytes, Map.of("Cache-Control", cacheControl), "frame-ancestors 'none'");
    }

    private static String contentType(String path) {
        int dot = path.lastIndexOf('.');
        if (dot < 0) return "application/octet-stream";
        return MIME.getOrDefault(path.substring(dot).toLowerCase(Locale.ROOT), "application/octet-stream");
    }

    private static String resource(String name) {
        try (var in = StaticFiles.class.getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException("Missing Blade web resource: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path realOrSame(Path dir) {
        try {
            return dir.toRealPath();
        } catch (IOException e) {
            return dir;
        }
    }

    private static Map<String, String> mimeTypes() {
        var map = new LinkedHashMap<String, String>();
        map.put(".html", "text/html; charset=utf-8");
        map.put(".js", "text/javascript; charset=utf-8");
        map.put(".mjs", "text/javascript; charset=utf-8");
        map.put(".css", "text/css; charset=utf-8");
        map.put(".svg", "image/svg+xml");
        map.put(".png", "image/png");
        map.put(".jpg", "image/jpeg");
        map.put(".jpeg", "image/jpeg");
        map.put(".webp", "image/webp");
        map.put(".gif", "image/gif");
        map.put(".ico", "image/x-icon");
        map.put(".json", "application/json; charset=utf-8");
        map.put(".txt", "text/plain; charset=utf-8");
        map.put(".xml", "application/xml; charset=utf-8");
        map.put(".woff2", "font/woff2");
        map.put(".woff", "font/woff");
        return Map.copyOf(map);
    }
}
