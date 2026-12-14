package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Read;
import dev.bladejava.Who;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.internal.model.JsonCodec;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enforces the package layer DAG in {@code docs/CONTRACT.md} and verifies that user code cannot reach {@code internal.*}.
 */
class ArchitectureTest {

    private static final List<String> LAYERS = List.of(
            "dev.bladejava.internal.spi",
            "dev.bladejava",
            "dev.bladejava.internal.model",
            "dev.bladejava.internal.data",
            "dev.bladejava.internal.run",
            "dev.bladejava.internal.web",
            "dev.bladejava.internal.parts",
            "dev.bladejava.internal.boot"
    );

    @Test
    void packagesFormStrictDownwardDag() throws Exception {
        var classesRoot = Path.of(Blade.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var rank = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < LAYERS.size(); i++) rank.put(LAYERS.get(i), i);

        var violations = new TreeSet<String>();
        var unknown = new TreeSet<String>();
        try (var stream = Files.walk(classesRoot.resolve("dev/bladejava"))) {
            for (var file : stream.filter(p -> p.toString().endsWith(".class")).toList()) {
                var model = ClassFile.of().parse(file);
                var fromClass = model.thisClass().asInternalName().replace('/', '.');
                var fromPkg = pkg(fromClass);
                if (!rank.containsKey(fromPkg)) {
                    unknown.add(fromPkg);
                    continue;
                }
                int fromRank = rank.get(fromPkg);
                for (var entry : model.constantPool()) {
                    if (!(entry instanceof ClassEntry ce)) continue;
                    var raw = ce.asInternalName();
                    if (raw.startsWith("[")) continue;
                    var toClass = raw.replace('/', '.');
                    if (!toClass.startsWith("dev.bladejava.")) continue;
                    var toPkg = pkg(toClass);
                    if (toPkg.equals(fromPkg)) continue;
                    if (!rank.containsKey(toPkg)) {
                        unknown.add(toPkg);
                        continue;
                    }
                    int toRank = rank.get(toPkg);
                    if (toRank > fromRank) {
                        violations.add(fromClass + " (" + fromPkg + ") -> " + toClass + " (" + toPkg + ")");
                    }
                    if (fromPkg.equals("dev.bladejava") && !toPkg.equals("dev.bladejava.internal.spi")) {
                        violations.add("public root leaks internal: " + fromClass + " -> " + toClass);
                    }
                }
            }
        }
        assertEquals(List.of(), new ArrayList<>(unknown), "Unexpected packages under dev.bladejava");
        assertEquals(List.of(), new ArrayList<>(violations), "Package layering / cycle violations found");
    }

    private static final Pattern IMPORT_DECL = Pattern.compile("(?m)^\\s*import\\s+(?:static\\s+)?(dev\\.bladejava\\.[A-Za-z0-9_.*]+)\\s*;");

    @Test
    void sourceImportsRespectLayerDag() throws Exception {
        var root = locateMainSources();
        var rank = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < LAYERS.size(); i++) rank.put(LAYERS.get(i), i);

        var violations = new TreeSet<String>();
        try (var stream = Files.walk(root)) {
            for (var file : stream.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                var rel = root.relativize(file).toString().replace('\\', '/');
                var className = "dev.bladejava." + rel.substring(0, rel.length() - 5).replace('/', '.');
                var fromPkg = pkg(className);
                Integer fromRank = rank.get(fromPkg);
                if (fromRank == null) continue;

                var source = Files.readString(file, StandardCharsets.UTF_8);
                var matcher = IMPORT_DECL.matcher(source);
                while (matcher.find()) {
                    var target = matcher.group(1);
                    String toPkg = target.endsWith(".*") ? target.substring(0, target.length() - 2) : pkg(target);
                    if (toPkg.equals(fromPkg) || !rank.containsKey(toPkg)) continue;
                    int toRank = rank.get(toPkg);
                    if (toRank > fromRank) {
                        violations.add(rel + " (" + fromPkg + ") imports " + target + " (" + toPkg + ")");
                    }
                    if (fromPkg.equals("dev.bladejava") && !toPkg.equals("dev.bladejava.internal.spi")) {
                        violations.add("public root source imports internal: " + rel + " -> " + target);
                    }
                }
            }
        }
        assertEquals(List.of(), new ArrayList<>(violations), "Upward or forbidden source imports found");
    }

    static class TouchesInternal {
        @Read(Who.EVERYONE)
        String peek() {
            return JsonCodec.print(Map.of("ok", true));
        }
    }

    @Test
    void startupRefusesUserCodeReferencingInternalPackages() {
        var error = assertThrows(IllegalStateException.class, () -> {
            try (var ignored = Server.start(new TouchesInternal())) {
                // should fail at startup
            }
        });
        assertTrue(error.getMessage().contains("internal Blade class dev.bladejava.internal.model.JsonCodec"), error.getMessage());
    }

    private static final Pattern STRING_OR_TEXT_BLOCK = Pattern.compile("\"\"\"(.*?)\"\"\"|\"((?:\\\\.|[^\"\\\\\\r\\n])*)\"", Pattern.DOTALL);
    private static final Pattern HTML_TAG = Pattern.compile("<(?:!doctype|html|head|body|style|script|div|form|table|section|header|main|nav|button|input|select|label|h[1-6]|ul|ol|li|tr|td|th|pre|p)\\b", Pattern.CASE_INSENSITIVE);

    @Test
    void noEmbeddedHtmlTemplatesInJavaSources() throws Exception {
        var root = locateMainSources();
        var violations = new ArrayList<String>();
        try (var stream = Files.walk(root)) {
            for (var file : stream.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                var source = Files.readString(file, StandardCharsets.UTF_8);
                var rel = root.relativize(file).toString().replace('\\', '/');
                if (source.toLowerCase(Locale.ROOT).contains("<!doctype html>")) {
                    violations.add(rel + ": contains <!doctype html>");
                }
                var matcher = STRING_OR_TEXT_BLOCK.matcher(source);
                while (matcher.find()) {
                    var literal = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                    if (literal.length() > 200 && HTML_TAG.matcher(literal).find()) {
                        violations.add(rel + ": contains HTML template literal longer than 200 chars (" + literal.length() + " chars)");
                    }
                }
            }
        }
        assertEquals(List.of(), violations, "HTML templates must live in resources, not in Java source files");
    }

    @Test
    void noCodeSourceUrlGetPathCalls() throws Exception {
        // URL.getPath() returns "/C:/..." on Windows, which throws InvalidPathException in Path.of(...).
        var root = locateMainSources();
        var violations = new ArrayList<String>();
        try (var stream = Files.walk(root)) {
            for (var file : stream.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                var source = Files.readString(file, StandardCharsets.UTF_8);
                if (source.contains(".getLocation().getPath()") || source.contains(".getLocation().getFile()")) {
                    violations.add(root.relativize(file).toString().replace('\\', '/'));
                }
            }
        }
        assertEquals(List.of(), violations, "Use Path.of(url.toURI()) instead of URL.getPath() for Windows compatibility");
    }

    private static Path locateMainSources() {
        for (var candidate : List.of(Path.of("src/main/java/dev/bladejava"), Path.of("blade/src/main/java/dev/bladejava"))) {
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IllegalStateException("Could not locate src/main/java/dev/bladejava from " + Path.of("").toAbsolutePath());
    }

    private static String pkg(String className) {
        int dot = className.lastIndexOf('.');
        return dot > 0 ? className.substring(0, dot) : "";
    }
}
