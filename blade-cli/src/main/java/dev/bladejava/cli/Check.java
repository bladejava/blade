package dev.bladejava.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/**
 * Compiles Java and the page, runs the tests, and prints each test name as a sentence.
 */
final class Check {
    private Check() {}

    static int run(String[] args) throws IOException, InterruptedException {
        if (args.length != 0) throw new Main.Failure("Usage: blade check");
        var project = new Project();
        clearReports();
        project.clean();

        Postgres started = null;
        Map<String, String> env = new HashMap<>();
        try {
            var givenDb = System.getenv("DATABASE_URL");
            if (givenDb == null || givenDb.isBlank()) {
                var data = Path.of(System.getenv().getOrDefault("BLADE_DATA", "data"));
                var running = Postgres.runningUrl(data);
                if (running.isPresent()) {
                    env.put("DATABASE_URL", running.get());
                } else {
                    started = Postgres.in(data);
                    env.put("DATABASE_URL", started.start());
                }
            }

            int mavenCode = Maven.run(env, "-Dmaven.compiler.parameters=true", "test");
            boolean programOk = mavenCode != 0 || checkProgram(project, env); // Java first: the page depends on it
            var results = readReports();

            for (var result : results) {
                var mark = switch (result.outcome) {
                    case PASSED -> "✓";
                    case FAILED -> "✗";
                    case SKIPPED -> "-";
                };
                var suffix = result.outcome == Outcome.SKIPPED ? " (skipped)" : "";
                IO.println(mark + " " + sentence(result.name) + suffix);
            }

            long passed = results.stream().filter(r -> r.outcome == Outcome.PASSED).count();
            long failed = results.stream().filter(r -> r.outcome == Outcome.FAILED).count();
            if (mavenCode != 0 || failed > 0 || !programOk) {
                IO.println("Checks failed (" + failed + " test failure(s)). Fix the errors above, then run blade check again.");
                return 1;
            }
            if (results.isEmpty()) {
                IO.println("It starts, and there are no tests. Add tests in src/test/java, then run blade check.");
                return 0;
            }
            IO.println("All " + passed + " checks passed. Next: blade build");
            return 0;
        } finally {
            if (started != null) started.stop();
        }
    }

    private static void clearReports() throws IOException {
        var reports = Path.of("target", "surefire-reports");
        if (!Files.isDirectory(reports)) return;
        try (var files = Files.list(reports)) {
            for (var file : files.toList()) {
                var name = file.getFileName().toString();
                if (name.startsWith("TEST-") && name.endsWith(".xml")) Files.deleteIfExists(file);
            }
        }
    }

    /**
     * Starts the program once on an empty database, because a project may have no test that does. The page is checked against the Java methods
     * as they are now, so blade.ts is written first.
     */
    private static boolean checkProgram(Project project, Map<String, String> env) throws IOException, InterruptedException {
        var compiled = project.compileChanges();
        if (compiled.isPresent()) { // the tests ran, so it is empty only when there is nothing to start
            try {
                if (Project.hasBlade(compiled.get().libraries()) && !starts(compiled.get(), env)) return false;
                if (!Client.sync(compiled.get())) return false;
            } finally {
                compiled.get().delete();
            }
        }
        if (!Web.exists()) return true;
        Web.install();
        return !Web.hasScript("check") || Web.npm("run", "--silent", "check") == 0;
    }

    private static boolean starts(Project.Compiled compiled, Map<String, String> env) throws IOException, InterruptedException {
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "@" + compiled.writeArgsFile("check.args"), "dev.bladejava.Blade", "--check").inheritIO();
        builder.environment().putAll(env);
        return builder.start().waitFor() == 0;
    }

    private enum Outcome { PASSED, FAILED, SKIPPED }

    private record TestResult(String name, Outcome outcome) {}

    private static List<TestResult> readReports() throws IOException {
        var reports = Path.of("target", "surefire-reports");
        if (!Files.isDirectory(reports)) return List.of();
        List<Path> xmls;
        try (var files = Files.list(reports)) {
            xmls = files.filter(p -> {
                var name = p.getFileName().toString();
                return name.startsWith("TEST-") && name.endsWith(".xml");
            }).sorted(Comparator.comparing(Path::toString)).toList();
        }
        var results = new ArrayList<TestResult>();
        var factory = DocumentBuilderFactory.newInstance();
        for (var xml : xmls) {
            try {
                var doc = factory.newDocumentBuilder().parse(xml.toFile());
                var cases = doc.getElementsByTagName("testcase");
                for (int i = 0; i < cases.getLength(); i++) {
                    if (!(cases.item(i) instanceof Element tc)) continue;
                    var name = tc.getAttribute("name");
                    var outcome = Outcome.PASSED;
                    if (tc.getElementsByTagName("failure").getLength() > 0
                            || tc.getElementsByTagName("error").getLength() > 0) {
                        outcome = Outcome.FAILED;
                    } else if (tc.getElementsByTagName("skipped").getLength() > 0) {
                        outcome = Outcome.SKIPPED;
                    }
                    results.add(new TestResult(name, outcome));
                }
            } catch (Exception e) {
                throw new Main.Failure("Could not read test report " + xml + ": " + e.getMessage());
            }
        }
        return results;
    }

    /** Converts a camelCase or snake_case test method name into a readable sentence. */
    static String sentence(String methodName) {
        var clean = methodName.replaceFirst("[\\(\\[].*$", "");
        if (clean.isEmpty()) return methodName;
        var spaced = clean
                .replace('_', ' ')
                .replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ")
                .replaceAll("(?<=[A-Z])(?=[A-Z][a-z])", " ")
                .strip();
        var words = spaced.split("\\s+");
        var out = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            var w = words[i];
            if (w.isEmpty()) continue;
            if (i > 0) out.append(' ');
            if (i == 0) {
                out.append(Character.toUpperCase(w.charAt(0)))
                        .append(w.substring(1).toLowerCase(Locale.ROOT));
            } else if (w.length() > 1 && w.equals(w.toUpperCase(Locale.ROOT)) && w.chars().anyMatch(Character::isLetter)) {
                out.append(w);
            } else {
                out.append(w.toLowerCase(Locale.ROOT));
            }
        }
        return out.toString();
    }
}
