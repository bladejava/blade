package dev.bladejava.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every page that shows a whole Java file compiles against Blade as it is, so the docs an agent reads are not wrong. */
class DocsTest {
    private static final Path DOCS = Path.of("src/main/resources/dev/bladejava/cli/docs");
    private static final Pattern JAVA = Pattern.compile("^```java\\n(.*?)^```", Pattern.DOTALL | Pattern.MULTILINE);
    /** Pages whose code uses a class from the other page. */
    private static final Map<String, String> TOGETHER = Map.of("booking.md", "stripe.md", "stripe.md", "booking.md");
    // shortcut: these need Apache POI and the AWS SDK, which this build does not download; compile them once the pages are cut out of examples/.
    private static final Set<String> OTHER_LIBRARIES = Set.of("excel.md", "s3.md");

    @TempDir
    Path dir;

    @Test
    void everyJavaFileInTheDocsCompiles() throws IOException {
        var classpath = Path.of("../blade/target/classes").toAbsolutePath().normalize() + File.pathSeparator + System.getProperty("java.class.path");
        var failed = new ArrayList<String>();
        int pages = 0;
        try (var files = Files.list(DOCS)) {
            for (var page : files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".md")).sorted().toList()) {
                if (OTHER_LIBRARIES.contains(page) || javaFiles(page).isEmpty()) continue;
                pages++;
                var out = Files.createDirectories(dir.resolve(page));
                var sources = new ArrayList<String>();
                for (var name : TOGETHER.containsKey(page) ? List.of(page, TOGETHER.get(page)) : List.of(page)) {
                    var code = javaFiles(name);
                    for (int i = 0; i < code.size(); i++) {
                        sources.add(Files.writeString(out.resolve(name.replace(".md", "") + i + ".java"), code.get(i)).toString());
                    }
                }
                var errors = new ByteArrayOutputStream();
                var args = new ArrayList<>(List.of("-proc:none", "-d", out.resolve("classes").toString(), "-cp", classpath));
                args.addAll(sources);
                if (ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new)) != 0) {
                    failed.add(page + ":\n" + errors);
                }
            }
        }
        assertTrue(pages > 30, "found " + pages + " pages with Java files");
        assertEquals(List.of(), failed);
    }

    @Test
    void noDriftAgainstFactsJson() throws Exception {
        var script = Path.of("../e2e/drift.py").toAbsolutePath().normalize();
        var proc = new ProcessBuilder("python3", script.toString())
                .directory(script.getParent().getParent().toFile())
                .redirectErrorStream(true)
                .start();
        var output = new String(proc.getInputStream().readAllBytes());
        assertEquals(0, proc.waitFor(), "e2e/drift.py reported drift:\n" + output);
    }

    private static List<String> javaFiles(String page) throws IOException {
        return JAVA.matcher(Files.readString(DOCS.resolve(page))).results().map(m -> m.group(1)).filter(code -> code.startsWith("package ")).toList();
    }
}
