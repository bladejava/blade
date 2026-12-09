package dev.bladejava.cli;

import java.io.File;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/**
 * The Maven project in the current directory. Blade's own Maven compiles it and finds its libraries, so that the pom
 * means the same here as in an IDE or in CI.
 * shortcut: one module with its classes in target/classes; ask Maven for both when someone needs more.
 */
final class Project {
    private static final Path SOURCES = Path.of("src", "main");
    private static final Path POM = Path.of("pom.xml");
    private static final String CLASSPATH_GOAL = "org.apache.maven.plugins:maven-dependency-plugin:3.11.0:build-classpath";

    /** The program's classes in a temporary directory of their own, and the jars they use. */
    record Compiled(Path dir, String mainClass, List<Path> libraries) {
        String classpath() {
            return Stream.concat(Stream.of(dir), libraries.stream()).map(Path::toString)
                    .collect(Collectors.joining(File.pathSeparator));
        }

        // In a file: Windows limits how long a command may be, and libraries make a long class path.
        Path writeArgsFile(String fileName) throws IOException {
            return Files.writeString(dir.resolve(fileName),
                    "-cp \"" + classpath().replace('\\', '/') + "\"",
                    Charset.forName(System.getProperty("native.encoding")));
        }

        void delete() throws IOException {
            Project.delete(dir);
        }
    }

    Project() {
        if (!Files.exists(POM)) {
            throw new Main.Failure("There is no pom.xml here. Run this command in the directory of a Maven project.");
        }
    }

    /** The artifactId of this pom.xml (ignoring any parent element), or the directory name if absent. */
    String artifactId() {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            var doc = factory.newDocumentBuilder().parse(POM.toFile());
            var children = doc.getDocumentElement().getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof Element el && el.getTagName().equals("artifactId")) {
                    var id = el.getTextContent().strip();
                    if (!id.isEmpty()) return id;
                }
            }
        } catch (Exception e) {
            // Fall back to directory name.
        }
        var cwd = Path.of("").toAbsolutePath().getFileName();
        return cwd == null ? "app" : cwd.toString();
    }

    /** Every file whose change means a restart, and when it was changed. */
    Map<Path, FileTime> sources() throws IOException {
        var times = new HashMap<Path, FileTime>();
        try (var files = Files.walk(SOURCES)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                var name = file.getFileName().toString();
                // Editors keep their own files next to the one being edited.
                if (!name.startsWith(".") && !name.endsWith("~")) times.put(file, Files.getLastModifiedTime(file));
            }
            times.put(POM, Files.getLastModifiedTime(POM));
        } catch (NoSuchFileException e) {
            // Something is being replaced or was deleted; the next look sees which.
        }
        return times;
    }

    /** Maven leaves what was deleted from src, such as a file of db/ or a test, in target, where it would still run. */
    void clean() throws IOException {
        var target = Path.of("target");
        for (var made : List.of("classes", "test-classes", "maven-status")) delete(target.resolve(made));
        if (!Files.isDirectory(target)) return;
        try (var files = Files.list(target)) { // also the jar of an older version
            for (var jar : files.filter(file -> Files.isRegularFile(file) && file.toString().endsWith(".jar")).toList()) Files.delete(jar);
        }
    }

    /** Empty when the program cannot run, after Maven or this method has printed why. */
    Optional<Compiled> compile() throws IOException, InterruptedException {
        clean();
        return compileChanges();
    }

    /** As compile, when target was cleaned a moment ago. */
    Optional<Compiled> compileChanges() throws IOException, InterruptedException {
        var list = Files.createTempFile("blade-", ".classpath");
        try {
            if (Maven.run("-q", "-Dmaven.compiler.parameters=true", "-DincludeScope=runtime", "-Dmdep.outputFile=" + list,
                    "compile", CLASSPATH_GOAL) != 0) return Optional.empty();
            var libraries = Arrays.stream(Files.readString(list).strip().split(File.pathSeparator))
                    .filter(path -> !path.isEmpty()).map(Path::of).toList();
            return copyClasses(libraries);
        } finally {
            Files.delete(list);
        }
    }

    /** Finds the entry class in classesDir, falling back to dev.bladejava.Blade when Blade is a dependency and no main exists. */
    static Optional<String> findMainClass(Path classesDir, List<Path> libraries) throws IOException {
        var mains = new ArrayList<Path>();
        if (Files.isDirectory(classesDir)) {
            try (var files = Files.walk(classesDir)) {
                for (var file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                    if (hasMain(file)) mains.add(file);
                }
            }
        }
        if (mains.size() > 1) {
            var starting = new ArrayList<Path>();
            for (var main : mains) {
                if (usesBlade(main)) starting.add(main);
            }
            if (!starting.isEmpty()) mains = starting;
        }
        if (mains.isEmpty() && hasBlade(libraries)) return Optional.of("dev.bladejava.Blade");
        if (mains.size() != 1) {
            System.err.println("src/main/java needs one class with a main method that calls Blade.run. Found: "
                    + (mains.isEmpty() ? "none" : mains.stream().map(main -> className(classesDir, main)).toList()) + "\n");
            return Optional.empty();
        }
        return Optional.of(className(classesDir, mains.getFirst()));
    }

    static boolean hasBlade(List<Path> libraries) {
        for (var lib : libraries) {
            if (Files.isDirectory(lib) && Files.isRegularFile(lib.resolve("dev/bladejava/Blade.class"))) return true;
            if (!Files.isRegularFile(lib) || !lib.toString().endsWith(".jar")) continue;
            try (var zip = new ZipFile(lib.toFile())) {
                if (zip.getEntry("dev/bladejava/Blade.class") != null) return true;
            } catch (IOException e) {
                // Ignore unreadable jar.
            }
        }
        return false;
    }

    /** The program runs from a copy: the next compile empties target/classes, also when it fails. */
    private static Optional<Compiled> copyClasses(List<Path> libraries) throws IOException {
        var classes = Path.of("target", "classes");
        var out = Files.createTempDirectory("blade-");
        if (Files.isDirectory(classes)) {
            try (var files = Files.walk(classes)) {
                for (var file : files.skip(1).toList()) {
                    Files.copy(file, out.resolve(classes.relativize(file)));
                }
            }
        }
        var mainClass = findMainClass(out, libraries);
        if (mainClass.isEmpty()) {
            delete(out);
            return Optional.empty();
        }
        var child = Files.createDirectories(out.resolve("dev").resolve("bladejava").resolve("cli")).resolve("Child.class");
        try (var in = Child.class.getResourceAsStream("Child.class")) {
            Files.copy(in, child);
        }
        return Optional.of(new Compiled(out, mainClass.get(), libraries));
    }

    private static boolean hasMain(Path classFile) throws IOException {
        return ClassFile.of().parse(classFile).methods().stream().anyMatch(method -> method.methodName().equalsString("main")
                && (method.methodType().equalsString("()V") || method.methodType().equalsString("([Ljava/lang/String;)V")));
    }

    private static String className(Path root, Path classFile) {
        return root.relativize(classFile).toString().replace(File.separatorChar, '.').replaceAll("\\.class$", "");
    }

    static void delete(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (var files = Files.walk(dir)) {
            for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    static void copyTree(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from)) return;
        Files.createDirectories(to);
        try (var files = Files.walk(from)) {
            for (var file : files.skip(1).toList()) {
                var target = to.resolve(from.relativize(file));
                if (Files.isDirectory(file)) Files.createDirectories(target);
                else Files.copy(file, target);
            }
        }
    }

    private static boolean usesBlade(Path classFile) throws IOException {
        for (var entry : ClassFile.of().parse(classFile).constantPool()) {
            if (entry instanceof ClassEntry type && type.asInternalName().equals("dev/bladejava/Blade")) return true;
        }
        return false;
    }
}
