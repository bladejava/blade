package dev.bladejava.cli;

import java.io.IOException;
import java.lang.ProcessBuilder.Redirect;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Generates typed {@code blade.ts} from the project's Blade actions via {@code dev.bladejava.Blade --client}, which also
 * keeps a {@code blade.react.ts} beside it up to date.
 */
final class Client {
    private Client() {}

    static int run(String[] args) throws IOException, InterruptedException {
        boolean react = args.length == 2 && args[1].equals("--react");
        if (args.length != (react ? 2 : 1) || args[0].isBlank() || args[0].startsWith("-")) {
            throw new Main.Failure("Usage: blade client <file> [--react]");
        }
        var target = Path.of(args[0]).toAbsolutePath().normalize();
        var project = new Project();
        var compiled = project.compile();
        if (compiled.isEmpty()) return 1;
        try {
            if (!Project.hasBlade(compiled.get().libraries())) {
                throw new Main.Failure("This project does not depend on Blade (dev.bladejava:blade).");
            }
            var sibling = target.resolveSibling(target.getFileName().toString().replaceFirst("\\.tsx?$", "") + ".react.ts");
            if (react && !Files.exists(sibling)) { // there, so Blade writes it
                Files.createDirectories(sibling.getParent());
                Files.createFile(sibling);
            }
            int code = generate(compiled.get(), target, true);
            if (code != 0) return code;
            IO.println("Wrote " + args[0]);
            return 0;
        } finally {
            compiled.get().delete();
        }
    }

    /** Writes web/src/blade.ts again when the Java methods it describes have changed. False when it could not, and the reason is printed. */
    static boolean sync(Project.Compiled compiled) throws IOException, InterruptedException {
        if (!Files.isDirectory(Web.DIR) || !Project.hasBlade(compiled.libraries())) return true;
        var target = Web.DIR.resolve("src").resolve("blade.ts");
        var before = Files.isRegularFile(target) ? Files.readString(target) : "";
        if (generate(compiled, target, false) != 0) return false;
        if (!Files.readString(target).equals(before)) IO.println("Updated " + target);
        return true;
    }

    /** Runs {@code dev.bladejava.Blade --client <out>} using the compiled project classpath. */
    static int generate(Project.Compiled compiled, Path out, boolean inheritOutput)
            throws IOException, InterruptedException {
        var argsFile = compiled.writeArgsFile("client.args");
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var builder = new ProcessBuilder(java, "@" + argsFile, "dev.bladejava.Blade", "--client",
                out.toAbsolutePath().normalize().toString());
        if (inheritOutput) {
            builder.redirectOutput(Redirect.INHERIT).redirectError(Redirect.INHERIT);
            return builder.start().waitFor();
        }
        builder.redirectErrorStream(true);
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = process.waitFor();
        if (code != 0 && !output.isBlank()) {
            System.err.print(output.endsWith("\n") ? output : output + "\n");
        }
        return code;
    }
}
